import { useLanguage } from '@/contexts/LanguageContext';
import { READABLE_MAX_WIDTH } from '@/hooks/use-adaptive-layout';
import { useThemeColor } from '@/hooks/use-theme-color';
import { toDisplayText } from '@/utils/CardText';
import { FlashcardData, parseFlashcardsCsv } from '@/utils/CsvParser';
import { getCachedData, recordConfusion, recordQuizCompleted, setCachedData, updateUserStats } from '@/utils/Storage';
import * as Haptics from '@/utils/AppHaptics';
import { getPrefsSync, subscribePrefs } from '@/utils/Preferences';
import { Stack, useLocalSearchParams, useRouter } from 'expo-router';
import { Check, FileWarning, Trophy, X } from 'lucide-react-native';
import React, { useEffect, useMemo, useRef, useState } from 'react';
import { ActivityIndicator, ScrollView, StyleSheet, Text, TouchableOpacity, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import MarkdownRenderer from '../components/MarkdownRenderer';
import { Button } from '../components/ui/Button';

interface QuizOption {
    text: string;
    cardIndex: number; // which card this answer belongs to (for confusion pairs)
}

interface Question {
    prompt: string;
    correct: string;
    cardIndex: number; // index of the prompt's card in the deck
    options: QuizOption[]; // shuffled, includes correct
}

function shuffle<T>(arr: T[]): T[] {
    const a = [...arr];
    for (let i = a.length - 1; i > 0; i--) {
        const j = Math.floor(Math.random() * (i + 1));
        [a[i], a[j]] = [a[j], a[i]];
    }
    return a;
}

// Build multiple-choice questions: prompt = question, correct = its answer,
// distractors = three other cards' answers (deduped). Each answer remembers
// which card it came from so wrong picks can be logged as confusion pairs.
function buildQuestions(cards: FlashcardData[], maxQuestions: number): Question[] {
    const clean = cards
        .map((c, i) => ({ ...c, idx: i }))
        .filter(c => c.question?.trim() && c.answer?.trim());

    // First card owning each distinct answer. Answers are deduped by what the
    // user actually sees (markup stripped), so `==Paris==` and `Paris` never
    // show up as two seemingly identical choices.
    const ownerByAnswer = new Map<string, { text: string; cardIndex: number }>();
    for (const c of clean) {
        const key = toDisplayText(c.answer).trim();
        if (key && !ownerByAnswer.has(key)) ownerByAnswer.set(key, { text: c.answer.trim(), cardIndex: c.idx });
    }
    if (ownerByAnswer.size < 4) return [];
    const answerEntries = Array.from(ownerByAnswer.entries());

    return shuffle(clean).slice(0, maxQuestions).map(card => {
        const correct = card.answer.trim();
        const correctKey = toDisplayText(correct).trim();
        const distractors: QuizOption[] = [];
        const pool = shuffle(answerEntries.filter(([key]) => key !== correctKey));
        for (const [, entry] of pool) {
            if (distractors.length >= 3) break;
            distractors.push({ text: entry.text, cardIndex: entry.cardIndex });
        }
        return {
            prompt: card.question,
            correct,
            cardIndex: card.idx,
            options: shuffle([{ text: correct, cardIndex: card.idx }, ...distractors]),
        };
    });
}

export default function QuizScreen() {
    const { id, uri, name } = useLocalSearchParams<{ id: string; uri: string; name?: string }>();
    const insets = useSafeAreaInsets();
    const router = useRouter();
    const { t } = useLanguage();

    const [cards, setCards] = useState<FlashcardData[] | null>(null);
    const [loading, setLoading] = useState(true);
    const [cardTextScale, setCardTextScale] = useState(getPrefsSync().cardTextScale);
    const [studySessionLength, setStudySessionLength] = useState(getPrefsSync().studySessionLength);
    useEffect(() => subscribePrefs(prefs => {
        setCardTextScale(prefs.cardTextScale);
        setStudySessionLength(prefs.studySessionLength);
    }), []);
    const [index, setIndex] = useState(0);
    const [selected, setSelected] = useState<string | null>(null);
    const [score, setScore] = useState(0);
    const [done, setDone] = useState(false);
    const [openedAt] = useState(() => Date.now());
    const lastTickRef = useRef(openedAt);

    const backgroundColor = useThemeColor({}, 'background');
    const textColor = useThemeColor({}, 'text');
    const mutedForeground = useThemeColor({}, 'mutedForeground');
    const secondaryBg = useThemeColor({}, 'secondary');
    const primaryColor = useThemeColor({}, 'primary');
    const cardColor = useThemeColor({}, 'card');
    const successColor = useThemeColor({}, 'success');
    const warningColor = useThemeColor({}, 'warning');
    const dangerColor = useThemeColor({}, 'danger');

    useEffect(() => {
        (async () => {
            if (!id || !uri) { setLoading(false); return; }
            try {
                let parsed = await getCachedData<FlashcardData[]>(id);
                if (!parsed) {
                    parsed = await parseFlashcardsCsv(uri);
                    if (parsed.length > 0) await setCachedData(id, parsed);
                }
                setCards(parsed || []);
            } catch (e) {
                console.error('Error loading quiz cards:', e);
                setCards([]);
            } finally {
                setLoading(false);
            }
        })();
    }, [id, uri]);

    const questions = useMemo(() => (cards ? buildQuestions(cards, studySessionLength) : []), [cards, studySessionLength]);
    const current = questions[index];

    // Both refs are re-armed by the effect below once the next question is
    // on screen. Resetting them inside the tap handlers let a fast double
    // tap through before the re-render: two options answered (two reviews
    // counted), or the index advanced twice, skipping a question.
    const answeredRef = useRef(false);
    const advancingRef = useRef(false);
    useEffect(() => {
        answeredRef.current = false;
        advancingRef.current = false;
    }, [index, questions]);

    const handleSelect = (option: QuizOption) => {
        if (selected || answeredRef.current) return; // already answered
        answeredRef.current = true;
        setSelected(option.text);
        const correct = option.text === current.correct;
        if (correct) {
            setScore(s => s + 1);
            Haptics.notificationAsync(Haptics.NotificationFeedbackType.Success);
        } else {
            Haptics.notificationAsync(Haptics.NotificationFeedbackType.Error);
            // Remember which two cards got mixed up ("confusion pair")
            if (id) recordConfusion(id, current.cardIndex, option.cardIndex).catch(() => { });
        }
        // Feed the gamification: quiz answers grant XP + keep the streak alive
        // eslint-disable-next-line react-hooks/purity -- false positive: handleSelect only runs from an option's onPress (created inside .map), never during render
        const now = Date.now();
        const delta = Math.min(Math.round((now - lastTickRef.current) / 1000), 60);
        lastTickRef.current = now;
        updateUserStats(1, delta, correct ? 5 : 0).catch(() => { });
    };

    const handleNext = () => {
        // A fast double-tap can fire before the re-render that hides this
        // button (once `answered` flips false) reaches the screen, which
        // would otherwise advance `index` by 2 and silently skip a question.
        if (advancingRef.current) return;
        advancingRef.current = true;
        if (index + 1 >= questions.length) {
            setDone(true);
            // Count the finished round for achievements + a small XP bonus
            recordQuizCompleted().catch(() => { });
        } else {
            setIndex(i => i + 1);
            setSelected(null);
        }
    };

    const restart = () => {
        setIndex(0);
        setSelected(null);
        setScore(0);
        setDone(false);
        answeredRef.current = false;
        advancingRef.current = false;
        lastTickRef.current = Date.now();
        // Re-shuffle by nudging cards reference
        setCards(c => (c ? [...c] : c));
    };

    if (loading) {
        return (
            <View style={[styles.container, styles.center, { backgroundColor }]}>
                <Stack.Screen options={{ title: t('quizTitle'), headerStyle: { backgroundColor }, headerTintColor: textColor, headerShadowVisible: false }} />
                <ActivityIndicator size="large" color={primaryColor} />
            </View>
        );
    }

    if (questions.length === 0) {
        return (
            <View style={[styles.container, styles.center, { backgroundColor, paddingHorizontal: 32 }]}>
                <Stack.Screen options={{ title: t('quizTitle'), headerStyle: { backgroundColor }, headerTintColor: textColor, headerShadowVisible: false }} />
                <FileWarning size={48} color={dangerColor} strokeWidth={2} />
                <Text style={[styles.emptyTitle, { color: textColor }]}>{t('quizNotEnoughCards')}</Text>
                <Text style={[styles.emptyText, { color: mutedForeground }]}>
                    {t('quizNotEnoughCardsText')}
                </Text>
                <Button title={t('swipeGoBack')} onPress={() => router.back()} style={{ marginTop: 8, width: 200 }} />
            </View>
        );
    }

    if (done) {
        const pct = Math.round((score / questions.length) * 100);
        return (
            <View style={[styles.container, styles.center, { backgroundColor, paddingBottom: insets.bottom }]}>
                <Stack.Screen options={{ title: name || t('quizTitle'), headerStyle: { backgroundColor }, headerTintColor: textColor, headerShadowVisible: false }} />
                <View style={[styles.trophyWrap, { backgroundColor: warningColor + '1F' }]}>
                    <Trophy size={56} color={warningColor} strokeWidth={1.5} />
                </View>
                <Text style={[styles.resultScore, { color: textColor }]}>{score} / {questions.length}</Text>
                <Text style={[styles.resultPct, { color: primaryColor }]}>{t('quizPctCorrect').replace('{n}', String(pct))}</Text>
                <Text style={[styles.emptyText, { color: mutedForeground }]}>
                    {pct >= 80 ? t('quizExcellent') : pct >= 50 ? t('quizNiceKeepPracticing') : t('quizKeepAtIt')}
                </Text>
                <View style={{ width: '100%', maxWidth: 300, gap: 12, marginTop: 24 }}>
                    <Button title={t('focusTryAgain')} onPress={restart} style={{ height: 52 }} />
                    <Button title={t('swipeDone')} variant="secondary" onPress={() => router.back()} style={{ height: 52 }} />
                </View>
            </View>
        );
    }

    const answered = selected !== null;

    return (
        <View style={[styles.container, { backgroundColor, paddingBottom: insets.bottom + 16 }]}>
            <Stack.Screen options={{ title: name || t('quizTitle'), headerStyle: { backgroundColor }, headerTintColor: textColor, headerShadowVisible: false }} />

            <View style={styles.progressWrap}>
                <View style={[styles.progressTrack, { backgroundColor: secondaryBg }]}>
                    <View style={[styles.progressFill, { width: `${((index) / questions.length) * 100}%`, backgroundColor: primaryColor }]} />
                </View>
                <Text style={[styles.progressText, { color: mutedForeground }]}>
                    {t('quizProgress').replace('{n}', String(index + 1)).replace('{total}', String(questions.length)).replace('{score}', String(score))}
                </Text>
            </View>

            <ScrollView contentContainerStyle={styles.scroll} showsVerticalScrollIndicator={false}>
                <View style={[styles.questionCard, { backgroundColor: cardColor, borderColor: secondaryBg }]}>
                    <Text style={[styles.qLabel, { color: mutedForeground }]}>{t('quizQuestionN').replace('{n}', String(index + 1))}</Text>
                    <MarkdownRenderer content={current.prompt} fontSize={20 * cardTextScale} />
                </View>

                <View style={{ gap: 12, marginTop: 20 }}>
                    {current.options.map((option, i) => {
                        const isCorrect = option.text === current.correct;
                        const isChosen = option.text === selected;
                        // The result shows as a tinted background plus a check or
                        // cross; the frame stays neutral (no status-colored border)
                        let bg = cardColor;
                        let icon = null;
                        if (answered) {
                            if (isCorrect) { bg = successColor + '1F'; icon = <Check size={18} color={successColor} strokeWidth={3} />; }
                            else if (isChosen) { bg = dangerColor + '1F'; icon = <X size={18} color={dangerColor} strokeWidth={3} />; }
                        }
                        const resultLabel = answered && isCorrect ? t('typeCorrect') : answered && isChosen ? t('typeNotQuite') : null;
                        return (
                            <TouchableOpacity
                                key={i}
                                style={[styles.option, { backgroundColor: bg, borderColor: secondaryBg }]}
                                onPress={() => handleSelect(option)}
                                activeOpacity={answered ? 1 : 0.7}
                                disabled={answered}
                                accessibilityRole="button"
                                accessibilityLabel={[toDisplayText(option.text), resultLabel].filter(Boolean).join(', ')}
                                accessibilityState={{ disabled: answered, selected: isChosen }}
                            >
                                <View style={{ flex: 1 }}>
                                    <MarkdownRenderer content={option.text} fontSize={15 * cardTextScale} />
                                </View>
                                {icon}
                            </TouchableOpacity>
                        );
                    })}
                </View>
            </ScrollView>

            {answered && (
                <View style={styles.footer}>
                    <Button
                        title={index + 1 >= questions.length ? t('quizSeeResults') : t('quizNextQuestion')}
                        onPress={handleNext}
                        style={{ height: 56 }}
                    />
                </View>
            )}
        </View>
    );
}

const styles = StyleSheet.create({
    container: { flex: 1 },
    center: { alignItems: 'center', justifyContent: 'center' },
    // Question, answers and buttons keep a readable width on iPad and open
    // foldables instead of spanning the whole screen
    progressWrap: { paddingHorizontal: 20, paddingTop: 12, gap: 8, width: '100%', maxWidth: READABLE_MAX_WIDTH, alignSelf: 'center' },
    progressTrack: { height: 8, borderRadius: 4, overflow: 'hidden' },
    progressFill: { height: '100%', borderRadius: 4 },
    progressText: { fontSize: 12, fontWeight: '700', textAlign: 'center' },
    scroll: { padding: 20, width: '100%', maxWidth: READABLE_MAX_WIDTH, alignSelf: 'center' },
    questionCard: {
        borderRadius: 22, padding: 22, borderWidth: 1.5, minHeight: 120,
    } as any,
    qLabel: { fontSize: 11, fontWeight: '900', letterSpacing: 1, marginBottom: 10 },
    option: {
        flexDirection: 'row', alignItems: 'center', gap: 10,
        borderRadius: 18, padding: 18, borderWidth: 2,
    },
    footer: { paddingHorizontal: 20, paddingTop: 8, width: '100%', maxWidth: READABLE_MAX_WIDTH, alignSelf: 'center' },
    trophyWrap: {
        width: 110, height: 110, borderRadius: 55, alignItems: 'center', justifyContent: 'center', marginBottom: 20,
    },
    resultScore: { fontSize: 44, fontWeight: '900', letterSpacing: -1 },
    resultPct: { fontSize: 20, fontWeight: '800', marginTop: 4, marginBottom: 12 },
    emptyTitle: { fontSize: 22, fontWeight: '900', marginTop: 16, marginBottom: 8, letterSpacing: -0.5 },
    emptyText: { fontSize: 15, lineHeight: 22, textAlign: 'center', maxWidth: 320 },
});
