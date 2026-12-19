import { useToast } from '@/components/ui/Toast';
import { TranslationKey } from '@/constants/translations';
import { useLanguage } from '@/contexts/LanguageContext';
import { readableColumn } from '@/hooks/use-adaptive-layout';
import { useThemeColor } from '@/hooks/use-theme-color';
import { FlashcardData, parseFlashcardsCsv } from '@/utils/CsvParser';
import { ConfusionPair, countDueCards, Deck, StudyDirection, addCardToDeck, deleteCardFromDeck, getCachedData, getConfusionPairs, getDecks, importCsvToDeck, localDateKey, resetDeckProgress, setCachedData, updateCardInDeck, updateDeckExamDate, updateDeckProgress, updateDeckStudyDirection } from '@/utils/Storage';
import DateTimePicker, { DateTimePickerEvent } from '@react-native-community/datetimepicker';
import * as DocumentPicker from 'expo-document-picker';
import * as Haptics from '@/utils/AppHaptics';
import { Stack, useFocusEffect, useLocalSearchParams, useRouter } from 'expo-router';
import * as Sharing from 'expo-sharing';
import { ArrowLeftRight, CalendarDays, CheckCircle2, Circle, Edit2, FileUp, FileWarning, GalleryVerticalEnd, HelpCircle, Keyboard, ListChecks, NotebookPen, Play, Plus, RotateCcw, Search, Share2, Trash2, X, Zap } from 'lucide-react-native';
import React, { useCallback, useState } from 'react';
import { ActivityIndicator, FlatList, ScrollView, StyleSheet, Text, TextInput, TouchableOpacity, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { exportSprigDeck } from '@/utils/SprigDeck';
import { CardImagePicker } from '../components/CardImagePicker';
import { CardTextInput } from '../components/CardTextInput';
import MarkdownRenderer from '../components/MarkdownRenderer';
import { isImageToken } from '@/utils/CardImages';
import { toDisplayText } from '@/utils/CardText';
import { filterDeckCards } from '@/utils/CardFilter';
import { plural } from '@/utils/AppLanguage';
import { Button } from '../components/ui/Button';
import { BottomSheet } from '../components/ui/BottomSheet';
import { useConfirm } from '../components/ui/ConfirmDialog';

type WordSplitterProps = {
    text: string;
    isFront: boolean;
    fontSize?: number;
    textColor: string;
    highlightColor: string;
    imagePlaceholder: string;
    onToggleWord: (text: string, word: string, wordIndex: number, isFront: boolean) => void;
};

function WordSplitter({ text, isFront, fontSize = 24, textColor, highlightColor, imagePlaceholder, onToggleWord }: WordSplitterProps) {
    const words = text.split(/(\s+)/);
    let actualWordCount = 0;

    return (
        <View style={styles.clickableTextContainer}>
            {words.map((w, i) => {
                if (w.trim().length === 0) return <Text key={i} style={[styles.wordText, { fontSize, color: textColor }]}>{w}</Text>;
                const currentId = actualWordCount++;
                // Image tokens aren't prose — show a muted placeholder that
                // can't be highlighted (the token survives edits untouched).
                if (isImageToken(w)) {
                    return (
                        <Text key={i} style={[styles.wordText, styles.imagePlaceholder, { fontSize: fontSize - 4, color: textColor }]}>
                            {imagePlaceholder}
                        </Text>
                    );
                }
                const isHighlighted = w.startsWith('==') && w.endsWith('==');
                return (
                    <TouchableOpacity
                        accessibilityRole="button"
                        key={i}
                        activeOpacity={0.7}
                        onPress={() => onToggleWord(text, w, currentId, isFront)}
                        style={[
                            styles.wordChip,
                            isHighlighted && { backgroundColor: highlightColor }
                        ]}
                    >
                        <Text style={[
                            styles.wordText,
                            { color: isHighlighted ? '#000' : textColor, fontSize },
                            isHighlighted && styles.wordTextHighlighted
                        ]}>
                            {isHighlighted ? w.slice(2, -2) : w}
                        </Text>
                    </TouchableOpacity>
                );
            })}
        </View>
    );
}

// Route screen: /deck-details?id=… (phones, narrow windows, deep links)
export default function DeckDetailsScreen() {
    const { id } = useLocalSearchParams<{ id: string }>();
    return <DeckDetailsView id={id} />;
}

/**
 * Deck details. `embedded` renders it as the right-hand pane of the iPad
 * decks split view: no navigation-bar title of its own and no "go back".
 */
export function DeckDetailsView({ id, embedded = false, topInset = 0 }: { id: string; embedded?: boolean; topInset?: number }) {
    const router = useRouter();
    const insets = useSafeAreaInsets();
    const { showToast } = useToast();
    const confirm = useConfirm();
    const { t } = useLanguage();

    const [deck, setDeck] = useState<Deck | null>(null);
    const [cards, setCards] = useState<FlashcardData[]>([]);
    const [loading, setLoading] = useState(true);
    const [error, setError] = useState<TranslationKey | null>(null);

    const [addCardModalVisible, setAddCardModalVisible] = useState(false);
    const [newQuestion, setNewQuestion] = useState('');
    const [newAnswer, setNewAnswer] = useState('');

    const [editModalVisible, setEditModalVisible] = useState(false);
    const [editingIndex, setEditingIndex] = useState<number | null>(null);
    const [editQuestion, setEditQuestion] = useState('');
    const [editAnswer, setEditAnswer] = useState('');
    const [isEditHighlightMode, setIsEditHighlightMode] = useState(false);
    const [editFlipped, setEditFlipped] = useState(false);

    const [cardSearch, setCardSearch] = useState('');
    const [filterMode, setFilterMode] = useState<'all' | 'learned' | 'unsure' | 'new'>('all');
    const [confusions, setConfusions] = useState<ConfusionPair[]>([]);

    const backgroundColor = useThemeColor({}, 'background');
    const cardColor = useThemeColor({}, 'card');
    const textColor = useThemeColor({}, 'text');
    const mutedForeground = useThemeColor({}, 'mutedForeground');
    const accentColor = useThemeColor({}, 'primary');
    const primaryForeground = useThemeColor({}, 'primaryForeground');
    const secondaryBg = useThemeColor({}, 'secondary');
    const borderColor = useThemeColor({}, 'border');
    const successColor = useThemeColor({}, 'success');
    const warningColor = useThemeColor({}, 'warning');
    const dangerColor = useThemeColor({}, 'danger');
    const highlightColor = useThemeColor({}, 'highlight');

    useFocusEffect(
        useCallback(() => {
            async function loadDeckData() {
                if (!id) return;

                try {
                    const decks = await getDecks();
                    const currentDeck = decks.find(d => d.id === id);

                    if (!currentDeck) {
                        setError('deckDetailsNotFound');
                        setLoading(false);
                        return;
                    }
                    setDeck(currentDeck);

                    // Try cache first for speed
                    let parsedCards = await getCachedData<FlashcardData[]>(id);
                    if (!parsedCards) {
                        parsedCards = await parseFlashcardsCsv(currentDeck.uri);
                        if (parsedCards && parsedCards.length > 0) {
                            await setCachedData(id, parsedCards);
                        }
                    }

                    setCards(parsedCards || []);
                    setConfusions(await getConfusionPairs(id));
                } catch (e) {
                    console.error('Error loading deck data:', e);
                    setError('deckDetailsLoadFailed');
                } finally {
                    setLoading(false);
                }
            }
            loadDeckData();
        }, [id])
    );

    // The notebook is its own route (app/notebook.tsx), not a sheet — a
    // full-height editor is the only way the caret stays visible above the
    // keyboard while typing.
    const openNotebook = () => {
        if (!id) return;
        router.push({ pathname: '/notebook', params: { id, name: deck?.name || '' } });
    };

    // Add/save fire once per tap: a double tap used to add the card twice
    const savingCardRef = React.useRef(false);

    const handleAddCard = async () => {
        if (!newQuestion.trim() || !newAnswer.trim() || !id || savingCardRef.current) return;
        savingCardRef.current = true;
        try {
            await addCardToDeck(id, newQuestion, newAnswer);
            setNewQuestion('');
            setNewAnswer('');
            setAddCardModalVisible(false);

            // Reload cards from cache/storage
            const updatedCards = await getCachedData<FlashcardData[]>(id);
            if (updatedCards) setCards(updatedCards);

            const decks = await getDecks();
            const currentDeck = decks.find(d => d.id === id);
            if (currentDeck) setDeck(currentDeck);
            showToast({ message: t('deckDetailsCardAdded'), type: 'success' });
        } catch (e) {
            console.error('Error adding card:', e);
            showToast({ message: t('deckDetailsAddCardFailed'), type: 'error' });
        } finally {
            savingCardRef.current = false;
        }
    };

    const handleImportCsv = async () => {
        try {
            const result = await DocumentPicker.getDocumentAsync({
                type: ['text/csv', 'text/comma-separated-values', 'text/tab-separated-values', 'application/vnd.ms-excel', 'text/plain'],
                copyToCacheDirectory: true,
            });

            if (!result.canceled && result.assets && result.assets.length > 0 && id) {
                const asset = result.assets[0];
                const beforeCount = cards.length;
                await importCsvToDeck(id, asset.uri);

                // Reload data
                const updatedCards = await getCachedData<FlashcardData[]>(id);
                if (updatedCards) setCards(updatedCards);

                const decks = await getDecks();
                const currentDeck = decks.find(d => d.id === id);
                if (currentDeck) setDeck(currentDeck);

                const importedCount = (updatedCards?.length || 0) - beforeCount;
                if (importedCount > 0) {
                    showToast({ message: t(importedCount === 1 ? 'deckDetailsImportedOne' : 'deckDetailsImportedMany').replace('{n}', String(importedCount)), type: 'success' });
                } else {
                    showToast({ message: t('deckDetailsNoImportPairs'), type: 'warning' });
                }
            }
        } catch (e) {
            console.error(e);
            showToast({ message: t('deckDetailsImportFailed'), type: 'error' });
        }
    };

    const handleUpdateCard = async () => {
        if (!editQuestion.trim() || !editAnswer.trim() || editingIndex === null || !id || savingCardRef.current) return;
        savingCardRef.current = true;
        try {
            await updateCardInDeck(id, editingIndex, { question: editQuestion, answer: editAnswer });
            setEditModalVisible(false);

            // Reload cards from cache/storage
            const updatedCards = await getCachedData<FlashcardData[]>(id);
            if (updatedCards) setCards(updatedCards);
            showToast({ message: t('deckDetailsCardUpdated'), type: 'success' });
        } catch (e) {
            console.error('Error updating card:', e);
            showToast({ message: t('deckDetailsUpdateCardFailed'), type: 'error' });
        } finally {
            savingCardRef.current = false;
        }
    };

    const handleDeleteCard = async (index: number) => {
        const ok = await confirm({
            title: t('deckDetailsDeleteFlashcard'),
            message: t('deckDetailsDeleteFlashcardMessage'),
            confirmText: t('delete'),
            destructive: true,
        });
        if (!ok || !id) return;
        await deleteCardFromDeck(id, index);
        setEditModalVisible(false);
        setEditingIndex(null);
        const updatedCards = await getCachedData<FlashcardData[]>(id);
        if (updatedCards) setCards(updatedCards);

        const decks = await getDecks();
        const currentDeck = decks.find(d => d.id === id);
        if (currentDeck) setDeck(currentDeck);
        showToast({ message: t('deckDetailsCardDeleted'), type: 'info' });
    };

    const cardQuery = cardSearch.trim().toLowerCase();
    const visibleCards = React.useMemo(
        () => filterDeckCards(cards || [], deck?.learnedIndices, deck?.unsureIndices, cardQuery, filterMode),
        [cards, cardQuery, filterMode, deck?.learnedIndices, deck?.unsureIndices]
    );
    // Per-row status lookups for the rendered window, without scanning the
    // index arrays for every row
    const learnedSet = React.useMemo(() => new Set(deck?.learnedIndices ?? []), [deck?.learnedIndices]);
    const unsureSet = React.useMemo(() => new Set(deck?.unsureIndices ?? []), [deck?.unsureIndices]);

    const handleSetDirection = async (direction: StudyDirection) => {
        if (!id) return;
        await updateDeckStudyDirection(id, direction);
        setDeck(d => (d ? { ...d, studyDirection: direction } : d));
        Haptics.impactAsync(Haptics.ImpactFeedbackStyle.Light);
    };

    // Exam countdown: pick a date, shift it, or clear it
    const [showExamPicker, setShowExamPicker] = useState(false);

    const clearExamDate = async () => {
        if (!id) return;
        await updateDeckExamDate(id, null);
        setDeck(d => (d ? { ...d, examDate: undefined } : d));
        Haptics.impactAsync(Haptics.ImpactFeedbackStyle.Light);
    };

    const onExamDatePicked = async (event: DateTimePickerEvent, date?: Date) => {
        setShowExamPicker(false);
        if (event.type !== 'set' || !date || !id) return;
        const dateKey = localDateKey(date);
        await updateDeckExamDate(id, dateKey);
        setDeck(d => (d ? { ...d, examDate: dateKey } : d));
        Haptics.impactAsync(Haptics.ImpactFeedbackStyle.Light);
    };

    const handleExportDeck = async () => {
        if (!deck?.uri) return;
        try {
            if (deck.type === 'pdf') {
                await Sharing.shareAsync(deck.uri, {
                    mimeType: 'application/pdf',
                    dialogTitle: t('deckDetailsExportDialog').replace('{name}', deck.name),
                });
                return;
            }
            // Card decks travel as .sprig: name, icon, cards AND images —
            // the recipient opens the file with Sprig and gets the full deck.
            const uri = await exportSprigDeck(deck);
            await Sharing.shareAsync(uri, {
                mimeType: 'application/octet-stream',
                dialogTitle: t('deckDetailsShareDialog').replace('{name}', deck.name),
            });
        } catch (e) {
            console.error('Error exporting deck:', e);
            showToast({ message: t('deckDetailsExportFailed'), type: 'error' });
        }
    };

    const handleResetProgress = async () => {
        const ok = await confirm({
            title: t('deckDetailsResetProgress'),
            message: t('deckDetailsResetProgressMessage'),
            confirmText: t('deckDetailsReset'),
            destructive: true,
        });
        if (!ok || !id) return;
        await resetDeckProgress(id);
        const decks = await getDecks();
        const currentDeck = decks.find(d => d.id === id);
        if (currentDeck) setDeck(currentDeck);
        showToast({ message: t('deckDetailsProgressReset'), type: 'info' });
    };

    const openEditMenu = (index: number, card: FlashcardData) => {
        setEditingIndex(index);
        setEditQuestion(card.question);
        setEditAnswer(card.answer);
        setEditFlipped(false);
        setIsEditHighlightMode(false);
        setEditModalVisible(true);
    };

    const toggleWordHighlight = (text: string, word: string, wordIndex: number, isFront: boolean) => {
        const words = text.split(/(\s+)/);
        let actualWordCount = 0;

        const newWords = words.map((w) => {
            if (w.trim().length === 0) return w;
            const currentId = actualWordCount++;
            if (currentId === wordIndex) {
                if (w.startsWith('==') && w.endsWith('==')) {
                    return w.slice(2, -2);
                } else {
                    return `==${w}==`;
                }
            }
            return w;
        });

        const newText = newWords.join('');
        if (isFront) setEditQuestion(newText);
        else setEditAnswer(newText);
        Haptics.impactAsync(Haptics.ImpactFeedbackStyle.Light);
    };

    const toggleProgress = async (index: number) => {
        if (!deck || !id) return;

        let learnedArr = [...(deck.learnedIndices || [])];
        let unsureArr = [...(deck.unsureIndices || [])];

        // Cycle: Unlearned -> Learned -> Unsure -> Unlearned
        if (!learnedArr.includes(index) && !unsureArr.includes(index)) {
            learnedArr.push(index);
        } else if (learnedArr.includes(index)) {
            learnedArr = learnedArr.filter(i => i !== index);
            unsureArr.push(index);
        } else {
            unsureArr = unsureArr.filter(i => i !== index);
        }

        const updatedDeck = { ...deck, learnedIndices: learnedArr, unsureIndices: unsureArr };
        setDeck(updatedDeck);
        await updateDeckProgress(id, learnedArr, unsureArr);
    };

    if (loading) {
        return (
            <View style={[styles.container, { backgroundColor }]}>
                {/* Simplified placeholder for faster visual feedback */}
                {!embedded && <Stack.Screen options={{ title: t('loading'), headerShadowVisible: false, headerStyle: { backgroundColor } }} />}
                <View style={{ flex: 1, justifyContent: 'center', alignItems: 'center' }}>
                    <ActivityIndicator size="large" color={accentColor} />
                    <Text style={{ marginTop: 12, fontSize: 13, color: mutedForeground, fontWeight: '600' }}>{t('deckDetailsPreparingCards')}</Text>
                </View>
            </View>
        );
    }

    if (error || !deck) {
        return (
            <View style={[styles.container, { backgroundColor, padding: 24 }]}>
                <FileWarning size={48} color={dangerColor} />
                <Text style={[styles.errorText, { color: textColor }]}>{t(error ?? 'deckDetailsSomethingWrong')}</Text>
                {!embedded && <Button title={t('swipeGoBack')} onPress={() => router.back()} />}
            </View>
        );
    }

    const learnedCount = deck.learnedIndices?.length || 0;
    const progress = (cards?.length || 0) > 0 ? (learnedCount / cards.length) * 100 : 0;
    
    // Neutral ink until the deck is fully learned (a traffic-light scale put
    // a fresh deck's "0%" in alarm red, and its yellow failed contrast)
    const progressColor = progress >= 100 ? successColor : textColor;

    const filterOptions: { key: typeof filterMode; label: string }[] = [
        { key: 'all', label: t('deckDetailsFilterAll') },
        { key: 'learned', label: t('deckDetailsFilterLearned') },
        { key: 'unsure', label: t('deckDetailsFilterUnsure') },
        { key: 'new', label: t('deckDetailsFilterNew') },
    ];

    const directionOptions: { key: StudyDirection; label: string }[] = [
        { key: 'normal', label: t('deckDetailsDirectionNormal') },
        { key: 'reversed', label: t('deckDetailsDirectionReversed') },
        { key: 'mixed', label: t('deckDetailsDirectionMixed') },
    ];

    return (
        <View style={[styles.container, { backgroundColor }]}>
            {!embedded && <Stack.Screen options={{
                title: deck.name,
                headerShadowVisible: false,
                headerStyle: { backgroundColor },
                headerTintColor: textColor,
            }} />}

            <FlatList
                data={visibleCards}
                keyExtractor={(item) => item.originalIndex.toString()}
                renderItem={({ item }) => {
                    const { card, originalIndex } = item;
                    const isLearned = learnedSet.has(originalIndex);
                    const isUnsure = unsureSet.has(originalIndex);

                    // Status is carried by the icon (and the screen reader label);
                    // the card frame stays neutral — no colored strip or border.
                    const statusLabel = t(isLearned ? 'deckDetailsFilterLearned' : isUnsure ? 'deckDetailsFilterUnsure' : 'deckDetailsFilterNew');

                    return (
                        <TouchableOpacity
                            activeOpacity={0.8}
                            onPress={() => toggleProgress(originalIndex)}
                            onLongPress={() => openEditMenu(originalIndex, card)}
                            style={[
                                styles.cardItem,
                                { backgroundColor: cardColor, borderColor }
                            ]}
                            accessibilityRole="button"
                            accessibilityLabel={[t('deckDetailsCardHash').replace('{n}', String(originalIndex + 1)), statusLabel, toDisplayText(card.question)].join(', ')}
                            accessibilityHint={t('a11yCardItemHint')}
                            accessibilityActions={[{ name: 'longpress', label: t('a11yEditCard') }]}
                            onAccessibilityAction={(e) => {
                                if (e.nativeEvent.actionName === 'longpress') openEditMenu(originalIndex, card);
                            }}
                        >
                            <View style={styles.cardMainContent}>
                                <View style={styles.cardHeaderSmall}>
                                    <Text style={[styles.cardIndex, { color: mutedForeground }]}>{t('deckDetailsCardHash').replace('{n}', String(originalIndex + 1))}</Text>
                                    {isLearned ? (
                                        <CheckCircle2 size={18} color={successColor} strokeWidth={3} />
                                    ) : isUnsure ? (
                                        <HelpCircle size={18} color={warningColor} strokeWidth={3} />
                                    ) : (
                                        <Circle size={18} color={mutedForeground} strokeWidth={3} />
                                    )}
                                </View>
                                <View style={styles.contentPreview}>
                                    <View style={styles.questionPreview}>
                                        <MarkdownRenderer content={card.question} fontSize={16} />
                                    </View>
                                    <View style={[styles.inlineDivider, { backgroundColor: secondaryBg }]} />
                                    <View style={styles.answerPreview}>
                                        <MarkdownRenderer content={card.answer} fontSize={14} color={mutedForeground} />
                                    </View>
                                </View>
                            </View>
                        </TouchableOpacity>
                    );
                }}
                ListHeaderComponent={
                    <View style={styles.headerDashboard}>
                        <View style={[styles.mainProgressCard, { backgroundColor: cardColor }]}>
                            <View style={[styles.progressCircleContainer, { backgroundColor: secondaryBg }]}>
                                <Text style={[styles.progressPercentage, { color: progressColor }]} maxFontSizeMultiplier={1.3} numberOfLines={1} adjustsFontSizeToFit minimumFontScale={0.7}>{Math.round(progress)}%</Text>
                                <Text style={[styles.progressLabel, { color: mutedForeground }]} numberOfLines={1} adjustsFontSizeToFit maxFontSizeMultiplier={1.3}>{t('mastery')}</Text>
                            </View>
                            <View style={styles.progressStatsRight}>
                                {/* Title gets the full column width. Sharing a row
                                    with the action buttons left it so narrow that
                                    a long first word broke mid-word ("Maestr /
                                    o Test…"), so the actions sit on their own row
                                    underneath. */}
                                <Text style={[styles.deckTitleLarge, { color: textColor }]} numberOfLines={2}>{deck.name}</Text>
                                {(() => {
                                    const learned = deck?.learnedIndices?.length || 0;
                                    const dueCount = countDueCards({ totalCards: cards.length, srsData: deck.srsData });
                                    return (
                                        <Text style={[styles.deckSubtitleSmall, { color: mutedForeground }]}>
                                            {plural(t, cards.length, 'cardsCountOne', 'deckDetailsCardsCount')}
                                            {'  ·  '}
                                            <Text style={{ color: cards.length > 0 && learned === cards.length ? successColor : mutedForeground }}>{t('deckDetailsLearnedCount').replace('{n}', String(learned))}</Text>
                                            {'  ·  '}
                                            {dueCount > 0 ? (
                                                <Text style={{ color: dangerColor, fontWeight: '700' }}>{t('homeDueCount').replace('{n}', String(dueCount))}</Text>
                                            ) : (
                                                <Text style={{ color: successColor, fontWeight: '700' }}>{t('deckDetailsAllClear')}</Text>
                                            )}
                                        </Text>
                                    );
                                })()}
                                <View style={styles.deckActions}>
                                    <TouchableOpacity
                                        style={[styles.miniAddBtn, { backgroundColor: secondaryBg }]}
                                        hitSlop={6}
                                        onPress={openNotebook}
                                        accessibilityLabel={t('deckDetailsNotebook')}
                                        accessibilityRole="button"
                                    >
                                        <NotebookPen size={15} color={accentColor} strokeWidth={3} />
                                    </TouchableOpacity>
                                    <TouchableOpacity
                                        style={[styles.miniAddBtn, { backgroundColor: secondaryBg }]}
                                        hitSlop={6}
                                        onPress={handleExportDeck}
                                        accessibilityLabel={t('a11yExportDeck')}
                                        accessibilityRole="button"
                                    >
                                        <Share2 size={15} color={accentColor} strokeWidth={3} />
                                    </TouchableOpacity>
                                    <TouchableOpacity
                                        style={[styles.miniAddBtn, { backgroundColor: secondaryBg }]}
                                        hitSlop={6}
                                        onPress={handleImportCsv}
                                        accessibilityLabel={t('a11yImportCardsCsv')}
                                        accessibilityRole="button"
                                    >
                                        <FileUp size={15} color={accentColor} strokeWidth={3} />
                                    </TouchableOpacity>
                                    <TouchableOpacity
                                        style={[styles.miniAddBtn, { backgroundColor: secondaryBg }]}
                                        hitSlop={6}
                                        onPress={() => setAddCardModalVisible(true)}
                                        accessibilityLabel={t('a11yAddFlashcard')}
                                        accessibilityRole="button"
                                    >
                                        <Plus size={15} color={accentColor} strokeWidth={3} />
                                    </TouchableOpacity>
                                </View>
                            </View>
                        </View>

                        {/* One primary action, then the other study modes as a
                            compact equal-width tile row - replaces four stacked
                            full-width buttons. */}
                        <View style={styles.studyBlock}>
                            <Button
                                title={t('deckDetailsReviewDue')}
                                onPress={() => {
                                    if (!deck?.uri) {
                                        showToast({ message: t('deckDetailsNoCardsToStudy'), type: 'error' });
                                        return;
                                    }
                                    router.push({
                                        pathname: '/swipe',
                                        params: { id, uri: deck.uri, name: deck?.name, mode: 'due' }
                                    });
                                }}
                                style={styles.mainActionBtn}
                                icon={<Play size={22} color={primaryForeground} fill={primaryForeground} />}
                            />
                            <View style={styles.modeRow}>
                                <TouchableOpacity
                                    style={[styles.modeTile, { backgroundColor: secondaryBg }]}
                                    onPress={() => {
                                        if (!deck?.uri) {
                                            showToast({ message: t('deckDetailsNoCardsToStudy'), type: 'error' });
                                            return;
                                        }
                                        router.push({ pathname: '/swipe', params: { id, uri: deck.uri, name: deck?.name, mode: 'all' } });
                                    }}
                                    activeOpacity={0.85}
                                    accessibilityLabel={t('a11yStudyAllCards')}
                                    accessibilityRole="button"
                                >
                                    <RotateCcw size={19} color={accentColor} strokeWidth={2.5} />
                                    <Text style={[styles.modeTileText, { color: textColor }]}>{t('deckDetailsStudyAll')}</Text>
                                </TouchableOpacity>
                                <TouchableOpacity
                                    style={[styles.modeTile, { backgroundColor: secondaryBg }]}
                                    onPress={() => {
                                        if (!deck?.uri) {
                                            showToast({ message: t('deckDetailsNoCardsToStudy'), type: 'error' });
                                            return;
                                        }
                                        if (cards.length < 4) {
                                            showToast({ message: t('deckDetailsQuizNeedsFour'), type: 'warning' });
                                            return;
                                        }
                                        router.push({ pathname: '/quiz', params: { id, uri: deck.uri, name: deck?.name } });
                                    }}
                                    activeOpacity={0.85}
                                    accessibilityLabel={t('a11yQuizMode')}
                                    accessibilityRole="button"
                                >
                                    <ListChecks size={19} color={accentColor} strokeWidth={2.5} />
                                    <Text style={[styles.modeTileText, { color: textColor }]}>{t('quizTitle')}</Text>
                                </TouchableOpacity>
                                <TouchableOpacity
                                    style={[styles.modeTile, { backgroundColor: secondaryBg }]}
                                    onPress={() => {
                                        if (!deck?.uri || cards.length === 0) {
                                            showToast({ message: t('deckDetailsNoCardsToStudy'), type: 'error' });
                                            return;
                                        }
                                        router.push({ pathname: '/feed', params: { id, uri: deck.uri, name: deck?.name } });
                                    }}
                                    activeOpacity={0.85}
                                    accessibilityLabel={t('a11yFeedMode')}
                                    accessibilityRole="button"
                                >
                                    <GalleryVerticalEnd size={19} color={accentColor} strokeWidth={2.5} />
                                    <Text style={[styles.modeTileText, { color: textColor }]}>{t('onboardFeed')}</Text>
                                </TouchableOpacity>
                                <TouchableOpacity
                                    style={[styles.modeTile, { backgroundColor: secondaryBg }]}
                                    onPress={() => {
                                        if (!deck?.uri || cards.length === 0) {
                                            showToast({ message: t('deckDetailsNoCardsToStudy'), type: 'error' });
                                            return;
                                        }
                                        router.push({ pathname: '/type', params: { id, uri: deck.uri, name: deck?.name } });
                                    }}
                                    activeOpacity={0.85}
                                    accessibilityLabel={t('a11yTypeMode')}
                                    accessibilityRole="button"
                                >
                                    <Keyboard size={19} color={accentColor} strokeWidth={2.5} />
                                    <Text style={[styles.modeTileText, { color: textColor }]}>{t('onboardType')}</Text>
                                </TouchableOpacity>
                            </View>
                        </View>

                        {/* Direction + exam grouped into one quiet options card
                            instead of two floating label rows. */}
                        {(() => {
                            const examSet = !!deck.examDate;
                            return (
                                <>
                                    <View style={[styles.optionsCard, { backgroundColor: cardColor }]}>
                                        <View style={styles.optionRow}>
                                            <Text style={[styles.optionLabel, { color: mutedForeground }]}>{t('deckDetailsDirection')}</Text>
                                            <View style={styles.optionChips}>
                                                {directionOptions.map(opt => {
                                                    const active = (deck.studyDirection || 'normal') === opt.key;
                                                    return (
                                                        <TouchableOpacity
                                                            key={opt.key}
                                                            style={[
                                                                styles.filterChip,
                                                                { backgroundColor: active ? accentColor : secondaryBg }
                                                            ]}
                                                            onPress={() => handleSetDirection(opt.key)}
                                                            hitSlop={{ top: 6, bottom: 6 }}
                                                            accessibilityRole="button"
                                                            accessibilityState={{ selected: active }}
                                                        >
                                                            <Text style={[
                                                                styles.filterChipText,
                                                                { color: active ? primaryForeground : mutedForeground }
                                                            ]}>
                                                                {opt.label}
                                                            </Text>
                                                        </TouchableOpacity>
                                                    );
                                                })}
                                            </View>
                                        </View>
                                        <View style={[styles.optionDivider, { backgroundColor: secondaryBg }]} />
                                        <View style={styles.optionRow}>
                                            <Text style={[styles.optionLabel, { color: mutedForeground }]}>{t('groveExam')}</Text>
                                            <View style={styles.optionChips}>
                                                <TouchableOpacity
                                                    style={[styles.filterChip, { backgroundColor: examSet ? secondaryBg : accentColor }]}
                                                    onPress={clearExamDate}
                                                    hitSlop={{ top: 6, bottom: 6 }}
                                                    accessibilityRole="button"
                                                    accessibilityState={{ selected: !examSet }}
                                                >
                                                    <Text style={[styles.filterChipText, { color: examSet ? mutedForeground : primaryForeground }]}>{t('deckDetailsOff')}</Text>
                                                </TouchableOpacity>
                                                <TouchableOpacity
                                                    style={[styles.filterChip, { backgroundColor: examSet ? accentColor : secondaryBg }]}
                                                    onPress={() => setShowExamPicker(true)}
                                                    accessibilityLabel={t('a11yPickExamDate')}
                                                    accessibilityRole="button"
                                                >
                                                    <CalendarDays size={13} color={examSet ? primaryForeground : mutedForeground} strokeWidth={2.5} />
                                                    <Text style={[styles.filterChipText, { color: examSet ? primaryForeground : mutedForeground }]}>
                                                        {examSet
                                                            ? new Date(deck.examDate! + 'T00:00:00').toLocaleDateString(undefined, { day: 'numeric', month: 'short' })
                                                            : t('deckDetailsPickDate')}
                                                    </Text>
                                                </TouchableOpacity>
                                            </View>
                                        </View>
                                        {showExamPicker && (
                                            <DateTimePicker
                                                value={deck.examDate ? new Date(deck.examDate + 'T00:00:00') : new Date()}
                                                mode="date"
                                                minimumDate={new Date()}
                                                onChange={onExamDatePicked}
                                            />
                                        )}
                                    </View>

                                </>
                            );
                        })()}

                        {confusions.length > 0 && (
                            <View style={styles.confusionSection}>
                                <View style={styles.confusionHeader}>
                                    <ArrowLeftRight size={16} color={warningColor} strokeWidth={2.5} />
                                    <Text style={[styles.confusionTitle, { color: textColor }]}>{t('deckDetailsOftenConfused')}</Text>
                                    <View style={{ flex: 1 }} />
                                    <TouchableOpacity
                                        style={[styles.drillBtn, { backgroundColor: secondaryBg }]}
                                        onPress={() => {
                                            if (!deck?.uri) return;
                                            // Union of every card involved in a confusion pair
                                            const indices = Array.from(new Set(confusions.flatMap(p => [p.cardA, p.cardB])))
                                                .filter(i => i >= 0 && i < cards.length);
                                            if (indices.length === 0) return;
                                            router.push({
                                                pathname: '/swipe',
                                                params: { id, uri: deck.uri, name: deck.name, mode: 'all', cards: indices.join(',') },
                                            });
                                        }}
                                        activeOpacity={0.85}
                                        accessibilityLabel={t('a11yDrillConfused')}
                                        accessibilityRole="button"
                                    >
                                        <Zap size={13} color={warningColor} strokeWidth={2.5} fill={warningColor} />
                                        <Text style={[styles.drillBtnText, { color: textColor }]}>{t('deckDetailsDrillThese')}</Text>
                                    </TouchableOpacity>
                                </View>
                                {confusions.map(pair => {
                                    const a = cards[pair.cardA];
                                    const b = cards[pair.cardB];
                                    if (!a || !b) return null;
                                    return (
                                        <View key={`${pair.cardA}-${pair.cardB}`} style={[styles.confusionCard, { backgroundColor: secondaryBg }]}>
                                            <View style={{ flex: 1, gap: 8 }}>
                                                <View>
                                                    <Text style={[styles.confusionQ, { color: textColor }]} numberOfLines={2}>{toDisplayText(a.question)}</Text>
                                                    <Text style={[styles.confusionA, { color: mutedForeground }]} numberOfLines={1}>→ {toDisplayText(a.answer)}</Text>
                                                </View>
                                                <View>
                                                    <Text style={[styles.confusionQ, { color: textColor }]} numberOfLines={2}>{toDisplayText(b.question)}</Text>
                                                    <Text style={[styles.confusionA, { color: mutedForeground }]} numberOfLines={1}>→ {toDisplayText(b.answer)}</Text>
                                                </View>
                                            </View>
                                            <View style={[styles.confusionBadge, { backgroundColor: warningColor + '1F' }]}>
                                                <Text style={[styles.confusionBadgeText, { color: warningColor }]}>{pair.count}×</Text>
                                            </View>
                                        </View>
                                    );
                                })}
                            </View>
                        )}

                        <View style={[styles.cardSearchBar, { backgroundColor: cardColor }]}>
                            <Search size={16} color={mutedForeground} />
                            <TextInput
                                style={[styles.cardSearchInput, { color: textColor }]}
                                placeholder={t('deckDetailsSearchCards')}
                                placeholderTextColor={mutedForeground}
                                value={cardSearch}
                                onChangeText={setCardSearch}
                                returnKeyType="search"
                                autoCorrect={false}
                            />
                            {cardSearch.length > 0 && (
                                <TouchableOpacity onPress={() => setCardSearch('')} hitSlop={8} accessibilityLabel={t('a11yClearSearch')} accessibilityRole="button">
                                    <X size={16} color={mutedForeground} />
                                </TouchableOpacity>
                            )}
                        </View>

                        <View style={styles.filterRow}>
                            {filterOptions.map(opt => (
                                <TouchableOpacity
                                    key={opt.key}
                                    style={[
                                        styles.filterChip,
                                        { backgroundColor: filterMode === opt.key ? accentColor : cardColor }
                                    ]}
                                    onPress={() => setFilterMode(opt.key)}
                                    hitSlop={{ top: 6, bottom: 6 }}
                                    accessibilityRole="button"
                                    accessibilityState={{ selected: filterMode === opt.key }}
                                >
                                    <Text style={[
                                        styles.filterChipText,
                                        { color: filterMode === opt.key ? primaryForeground : mutedForeground }
                                    ]}>
                                        {opt.label}
                                    </Text>
                                </TouchableOpacity>
                            ))}
                            <View style={{ flex: 1 }} />
                            <TouchableOpacity onPress={handleResetProgress} hitSlop={12} accessibilityRole="button">
                                <Text style={[styles.resetLink, { color: mutedForeground }]}>{t('deckDetailsReset')}</Text>
                            </TouchableOpacity>
                        </View>

                        {(cardQuery.length > 0 || filterMode !== 'all') && (
                            <Text style={[styles.filterResultText, { color: mutedForeground }]}>
                                {t('deckDetailsCardsShown').replace('{n}', String(visibleCards.length)).replace('{total}', String(cards.length))}
                            </Text>
                        )}
                    </View>
                }
                // In the iPad split it sits under the transparent navigation bar
                contentContainerStyle={[styles.listContent, readableColumn, { paddingTop: topInset, paddingBottom: insets.bottom + 110 }]}
                showsVerticalScrollIndicator={false}
                initialNumToRender={8}
                maxToRenderPerBatch={10}
                windowSize={11}
                removeClippedSubviews={true}
            />

            <View />

            {/* Add Card Modal */}
            <BottomSheet
                visible={addCardModalVisible}
                onClose={() => setAddCardModalVisible(false)}
                sheetStyle={[styles.modalContent, { backgroundColor, paddingBottom: Math.max(insets.bottom, 24) }]}
            >
                        <View style={styles.modalHeader}>
                            <Text style={[styles.modalTitle, { color: textColor }]}>{t('deckDetailsAddFlashcard')}</Text>
                            <TouchableOpacity onPress={() => setAddCardModalVisible(false)} accessibilityLabel={t('close')} accessibilityRole="button">
                                <X size={20} color={textColor} />
                            </TouchableOpacity>
                        </View>
                        <ScrollView showsVerticalScrollIndicator={false}>
                            <View style={{ gap: 20 }}>
                                <View style={{ gap: 10 }}>
                                    <CardTextInput
                                        label={t('swipeQuestion')}
                                        value={newQuestion}
                                        onChangeText={setNewQuestion}
                                        placeholder={t('deckDetailsQuestionPlaceholder')}
                                        multiline
                                    />
                                    <CardImagePicker text={newQuestion} onChangeText={setNewQuestion} />
                                </View>
                                <View style={{ gap: 10 }}>
                                    <CardTextInput
                                        label={t('swipeAnswer')}
                                        value={newAnswer}
                                        onChangeText={setNewAnswer}
                                        placeholder={t('deckDetailsAnswerPlaceholder')}
                                        multiline
                                    />
                                    <CardImagePicker text={newAnswer} onChangeText={setNewAnswer} />
                                </View>
                                <Button
                                    title={t('deckDetailsAddToDeck')}
                                    onPress={handleAddCard}
                                    style={{ marginTop: 12, height: 56, borderRadius: 16 }}
                                />
                            </View>
                        </ScrollView>
            </BottomSheet>

            {/* Edit Card Modal */}
            <BottomSheet
                visible={editModalVisible}
                onClose={() => setEditModalVisible(false)}
                sheetStyle={[styles.modalContent, { backgroundColor, paddingBottom: Math.max(insets.bottom, 24) }]}
            >
                        <View style={styles.modalHeader}>
                            <View>
                                <Text style={[styles.modalTitle, { color: textColor }]}>{t('deckDetailsEditFlashcard')}</Text>
                                <Text style={[styles.modalSubtitle, { color: mutedForeground }]}>{t('deckDetailsLongPressHint')}</Text>
                            </View>
                            <TouchableOpacity onPress={() => setEditModalVisible(false)} accessibilityLabel={t('close')} accessibilityRole="button">
                                <X size={24} color={textColor} />
                            </TouchableOpacity>
                        </View>

                        <View style={styles.editControls}>
                            <TouchableOpacity
                                accessibilityRole="button"
                                style={[styles.toggleBtn, !isEditHighlightMode && { backgroundColor: accentColor }]}
                                onPress={() => setIsEditHighlightMode(false)}
                            >
                                <Edit2 size={16} color={!isEditHighlightMode ? primaryForeground : textColor} />
                                <Text style={[styles.toggleBtnText, { color: !isEditHighlightMode ? primaryForeground : textColor }]}>{t('deckDetailsText')}</Text>
                            </TouchableOpacity>
                            <TouchableOpacity
                                accessibilityRole="button"
                                style={[styles.toggleBtn, isEditHighlightMode && { backgroundColor: accentColor }]}
                                onPress={() => setIsEditHighlightMode(true)}
                            >
                                <Play size={16} color={isEditHighlightMode ? primaryForeground : textColor} />
                                <Text style={[styles.toggleBtnText, { color: isEditHighlightMode ? primaryForeground : textColor }]}>{t('deckDetailsHighlights')}</Text>
                            </TouchableOpacity>
                            <View style={{ flex: 1 }} />
                            <TouchableOpacity
                                style={[styles.deleteBtn, { backgroundColor: dangerColor + '1F' }]}
                                onPress={() => editingIndex !== null && handleDeleteCard(editingIndex)}
                                accessibilityLabel={t('a11yDeleteFlashcard')}
                                accessibilityRole="button"
                            >
                                <Trash2 size={18} color={dangerColor} />
                            </TouchableOpacity>
                        </View>

                        <ScrollView showsVerticalScrollIndicator={false}>
                            <View style={{ gap: 20, paddingTop: 10 }}>
                                {isEditHighlightMode ? (
                                    <View style={[styles.highlightEditor, { backgroundColor: secondaryBg }]}>
                                        <Text style={[styles.editorLabel, { color: mutedForeground }]}>{editFlipped ? t('feedAnswerChip') : t('deckDetailsQuestionLabel')}</Text>
                                        <WordSplitter
                                            text={editFlipped ? editAnswer : editQuestion}
                                            isFront={!editFlipped}
                                            fontSize={20}
                                            textColor={textColor}
                                            highlightColor={highlightColor}
                                            imagePlaceholder={t('deckDetailsImagePlaceholder')}
                                            onToggleWord={toggleWordHighlight}
                                        />
                                        <TouchableOpacity
                                            accessibilityRole="button"
                                            style={[styles.miniFlipBtn, { backgroundColor: backgroundColor }]}
                                            onPress={() => setEditFlipped(!editFlipped)}
                                        >
                                            <RotateCcw size={14} color={textColor} />
                                            <Text style={[styles.miniFlipText, { color: textColor }]}>{t('deckDetailsSwitchSide')}</Text>
                                        </TouchableOpacity>
                                    </View>
                                ) : (
                                    <>
                                        <View style={{ gap: 10 }}>
                                            <CardTextInput
                                                label={t('swipeQuestion')}
                                                value={editQuestion}
                                                onChangeText={setEditQuestion}
                                                multiline
                                            />
                                            <CardImagePicker text={editQuestion} onChangeText={setEditQuestion} />
                                        </View>
                                        <View style={{ gap: 10 }}>
                                            <CardTextInput
                                                label={t('swipeAnswer')}
                                                value={editAnswer}
                                                onChangeText={setEditAnswer}
                                                multiline
                                            />
                                            <CardImagePicker text={editAnswer} onChangeText={setEditAnswer} />
                                        </View>
                                    </>
                                )}
                                <Button
                                    title={t('saveChanges')}
                                    onPress={handleUpdateCard}
                                    style={{ marginTop: 12, height: 56, borderRadius: 16 }}
                                />
                            </View>
                        </ScrollView>
            </BottomSheet>

        </View>
    );
}

const styles = StyleSheet.create({
    container: {
        flex: 1,
    },
    headerDashboard: {
        padding: 20,
        gap: 14,
    },
    mainProgressCard: {
        padding: 18,
        borderRadius: 24,
        flexDirection: 'row',
        alignItems: 'center',
        shadowColor: '#000',
        shadowOffset: { width: 0, height: 6 },
        shadowOpacity: 0.08,
        shadowRadius: 14,
        elevation: 5,
        borderWidth: 1,
        borderColor: 'rgba(0,0,0,0.05)',
    },
    progressCircleContainer: {
        width: 68,
        height: 68,
        borderRadius: 34,
        justifyContent: 'center',
        alignItems: 'center',
        paddingHorizontal: 6,
    },
    progressPercentage: {
        fontSize: 22,
        fontWeight: '900',
    },
    progressLabel: {
        fontSize: 9,
        fontWeight: '700',
        textTransform: 'uppercase',
        marginTop: -2,
    },
    miniAddBtn: {
        width: 36,
        height: 36,
        borderRadius: 18,
        alignItems: 'center',
        justifyContent: 'center',
    },
    cardSearchBar: {
        flexDirection: 'row',
        alignItems: 'center',
        gap: 10,
        marginTop: 16,
        paddingHorizontal: 14,
        height: 44,
        borderRadius: 14,
        borderWidth: 1,
        borderColor: 'rgba(0,0,0,0.05)',
    },
    cardSearchInput: {
        flex: 1,
        fontSize: 14,
        fontWeight: '500',
        height: '100%',
    },
    filterRow: {
        flexDirection: 'row',
        alignItems: 'center',
        gap: 8,
        marginTop: 12,
    },
    filterChip: {
        flexDirection: 'row',
        alignItems: 'center',
        gap: 5,
        paddingHorizontal: 14,
        paddingVertical: 8,
        borderRadius: 16,
    },
    filterChipText: {
        fontSize: 12,
        fontWeight: '700',
    },
    resetLink: {
        fontSize: 11,
        fontWeight: '700',
        textTransform: 'uppercase',
        letterSpacing: 0.3,
        textDecorationLine: 'underline',
    },
    filterResultText: {
        fontSize: 12,
        fontWeight: '600',
        marginTop: 10,
        marginLeft: 4,
    },
    optionsCard: {
        borderRadius: 18,
        paddingHorizontal: 16,
        paddingVertical: 4,
    },
    optionRow: {
        flexDirection: 'row',
        alignItems: 'center',
        justifyContent: 'space-between',
        paddingVertical: 10,
        minHeight: 48,
    },
    optionLabel: {
        fontSize: 11,
        fontWeight: '800',
        textTransform: 'uppercase',
        letterSpacing: 0.5,
    },
    optionChips: {
        flexDirection: 'row',
        gap: 6,
        flexWrap: 'wrap',
        justifyContent: 'flex-end',
        flexShrink: 1,
    },
    optionDivider: {
        height: 1,
        opacity: 0.6,
    },
    progressStatsRight: {
        flex: 1,
        marginLeft: 16,
    },
    deckActions: {
        flexDirection: 'row',
        gap: 6,
        flexShrink: 0,
        marginTop: 10,
    },
    deckTitleLarge: {
        marginBottom: 6,
        fontSize: 22,
        fontWeight: '800',
        letterSpacing: -0.5,
        lineHeight: 27,
    },
    deckSubtitleSmall: {
        fontSize: 13,
        marginTop: 4,
    },
    statsGrid: {
        flexDirection: 'row',
        marginTop: 12,
        borderRadius: 20,
        padding: 16,
        justifyContent: 'space-between',
        alignItems: 'center',
    },
    gridItem: {
        flex: 1,
        alignItems: 'center',
    },
    gridValue: {
        fontSize: 18,
        fontWeight: '800',
    },
    gridLabel: {
        fontSize: 10,
        fontWeight: '700',
        textTransform: 'uppercase',
        marginTop: 2,
    },
    gridDivider: {
        width: 1,
        height: 24,
    },
    listContent: {
        paddingTop: 0,
    },
    cardItem: {
        marginHorizontal: 16,
        marginBottom: 12,
        borderRadius: 16,
        flexDirection: 'row',
        overflow: 'hidden',
        borderWidth: 1,
        shadowColor: '#000',
        shadowOffset: { width: 0, height: 2 },
        shadowOpacity: 0.05,
        shadowRadius: 4,
        elevation: 2,
    },
    cardMainContent: {
        flex: 1,
        padding: 16,
    },
    cardHeaderSmall: {
        flexDirection: 'row',
        justifyContent: 'space-between',
        alignItems: 'center',
        marginBottom: 8,
    },
    cardIndex: {
        fontSize: 10,
        fontWeight: '900',
        letterSpacing: 1,
    },
    contentPreview: {
        flexDirection: 'column',
    },
    questionPreview: {
        marginBottom: 8,
    },
    inlineDivider: {
        height: 1,
        width: '100%',
        marginVertical: 4,
        opacity: 0.5,
    },
    answerPreview: {
        marginTop: 4,
    },
    errorText: {
        fontSize: 16,
        textAlign: 'center',
        marginVertical: 16,
    },
    fabContainer: {
        position: 'absolute',
        left: 0,
        right: 0,
        alignItems: 'center',
        justifyContent: 'center',
        paddingHorizontal: 32,
    },
    playButton: {
        height: 60,
        borderRadius: 30,
        flexDirection: 'row',
        alignItems: 'center',
        justifyContent: 'center',
        paddingHorizontal: 28,
        shadowColor: '#000',
        shadowOffset: { width: 0, height: 10 },
        shadowOpacity: 0.25,
        shadowRadius: 15,
        elevation: 10,
        minWidth: 200,
    },
    playIconWrapper: {
        width: 28,
        height: 28,
        borderRadius: 14,
        backgroundColor: 'rgba(255,255,255,0.2)',
        alignItems: 'center',
        justifyContent: 'center',
        marginRight: 10,
    },
    playButtonText: {
        fontSize: 17,
        fontWeight: '800',
        letterSpacing: -0.2,
    },
    modeSelector: {
        flexDirection: 'row',
        marginHorizontal: 16,
        marginTop: 0,
        marginBottom: 8,
        borderRadius: 14,
        padding: 4,
        gap: 6,
    },
    modeButton: {
        flex: 1,
        paddingVertical: 10,
        borderRadius: 10,
        alignItems: 'center',
        justifyContent: 'center',
    },
    modeText: {
        fontSize: 13,
        fontWeight: '700',
        textTransform: 'uppercase',
        letterSpacing: 0.5,
    },
    modalOverlay: {
        flex: 1,
        backgroundColor: 'rgba(0,0,0,0.6)',
        justifyContent: 'flex-end',
    },
    modalDismiss: {
        flex: 1,
    },
    modalContent: {
        borderTopLeftRadius: 32,
        borderTopRightRadius: 32,
        padding: 24,
        maxHeight: '80%',
    },
    modalHeader: {
        flexDirection: 'row',
        justifyContent: 'space-between',
        alignItems: 'center',
        marginBottom: 24,
    },
    modalTitle: {
        fontSize: 22,
        fontWeight: '900',
        letterSpacing: -0.5,
    },
    notebookToggleRow: {
        flexDirection: 'row',
        borderRadius: 12,
        padding: 4,
        gap: 4,
    },
    notebookToggleBtn: {
        flex: 1,
        alignItems: 'center',
        paddingVertical: 10,
        borderRadius: 9,
    },
    notebookToggleText: {
        fontSize: 14,
        fontWeight: '700',
    },
    notebookHint: {
        fontSize: 12,
        fontWeight: '500',
        marginTop: 10,
        marginLeft: 4,
    },
    notebookSavedRow: {
        flexDirection: 'row',
        alignItems: 'center',
        gap: 6,
        marginTop: 10,
        marginLeft: 4,
    },
    notebookSavedText: {
        fontSize: 12,
        fontWeight: '700',
    },
    notebookEmptyState: {
        alignItems: 'center',
        gap: 12,
        paddingVertical: 40,
    },
    notebookEmptyText: {
        fontSize: 14,
        fontWeight: '500',
        textAlign: 'center',
    },
    modalSubtitle: {
        fontSize: 12,
        fontWeight: '500',
        marginTop: 2,
    },
    editControls: {
        flexDirection: 'row',
        alignItems: 'center',
        padding: 4,
        backgroundColor: 'rgba(0,0,0,0.05)',
        borderRadius: 14,
        marginBottom: 20,
        gap: 4,
    },
    toggleBtn: {
        flexDirection: 'row',
        alignItems: 'center',
        paddingHorizontal: 16,
        paddingVertical: 8,
        borderRadius: 10,
        gap: 6,
    },
    toggleBtnText: {
        fontSize: 13,
        fontWeight: '700',
    },
    deleteBtn: {
        width: 40,
        height: 40,
        borderRadius: 12,
        alignItems: 'center',
        justifyContent: 'center',
        marginRight: 4,
    },
    highlightEditor: {
        padding: 24,
        borderRadius: 20,
        minHeight: 180,
        justifyContent: 'center',
        alignItems: 'center',
    },
    editorLabel: {
        fontSize: 10,
        fontWeight: '800',
        letterSpacing: 1.5,
        position: 'absolute',
        top: 16,
    },
    miniFlipBtn: {
        position: 'absolute',
        bottom: 12,
        right: 12,
        flexDirection: 'row',
        alignItems: 'center',
        paddingHorizontal: 10,
        paddingVertical: 6,
        borderRadius: 10,
        gap: 6,
        elevation: 2,
    },
    miniFlipText: {
        fontSize: 10,
        fontWeight: '700',
        textTransform: 'uppercase',
    },
    clickableTextContainer: {
        flexDirection: 'row',
        flexWrap: 'wrap',
        justifyContent: 'center',
        alignItems: 'center',
    },
    wordChip: {
        borderRadius: 4,
        paddingHorizontal: 2,
        marginVertical: 1,
    },
    wordText: {
        fontSize: 20,
        fontWeight: '500',
        textAlign: 'center',
    },
    imagePlaceholder: {
        opacity: 0.45,
        fontStyle: 'italic',
    },
    wordTextHighlightFront: {
        fontSize: 18,
    },
    studyBlock: {
        gap: 10,
    },
    modeRow: {
        flexDirection: 'row',
        gap: 10,
    },
    modeTile: {
        flex: 1,
        alignItems: 'center',
        justifyContent: 'center',
        gap: 6,
        paddingVertical: 12,
        borderRadius: 16,
    },
    modeTileText: {
        fontSize: 12,
        fontWeight: '800',
        letterSpacing: -0.2,
    },
    confusionSection: {
        marginHorizontal: 4,
        marginBottom: 16,
        gap: 10,
    },
    confusionHeader: {
        flexDirection: 'row',
        alignItems: 'center',
        gap: 8,
    },
    confusionTitle: {
        fontSize: 15,
        fontWeight: '800',
    },
    drillBtn: {
        flexDirection: 'row',
        alignItems: 'center',
        gap: 5,
        paddingHorizontal: 12,
        paddingVertical: 7,
        borderRadius: 12,
    },
    drillBtnText: {
        fontSize: 12,
        fontWeight: '900',
    },
    confusionCard: {
        flexDirection: 'row',
        alignItems: 'center',
        gap: 12,
        borderRadius: 18,
        padding: 14,
    },
    confusionQ: {
        fontSize: 14,
        fontWeight: '700',
    },
    confusionA: {
        fontSize: 12,
        fontWeight: '600',
        marginTop: 2,
    },
    confusionBadge: {
        paddingHorizontal: 10,
        paddingVertical: 6,
        borderRadius: 12,
    },
    confusionBadgeText: {
        fontSize: 13,
        fontWeight: '900',
    },
    mainActionBtn: {
        height: 56,
        borderRadius: 18,
    },
    wordTextHighlighted: {
        fontWeight: '800',
        color: '#000',
    }
});
