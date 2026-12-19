import { useLanguage } from '@/contexts/LanguageContext';
import { useTabPressReset } from '@/hooks/use-tab-press-reset';
import { DeckDetailsView } from '@/app/deck-details';
import { gridColumn, gridColumns, useAdaptiveLayout, useNavBarHeight } from '@/hooks/use-adaptive-layout';
import { useThemeColor } from '@/hooks/use-theme-color';
import { Stack, useFocusEffect, useLocalSearchParams, useRouter } from 'expo-router';
import * as DocumentPicker from 'expo-document-picker';
import * as Icons from 'lucide-react-native';
import { CalendarDays, ChevronRight, ClipboardPaste, FileUp, Folder as FolderIcon, FolderPlus, MoreVertical, Package, Plus, Search, Trash2, X } from 'lucide-react-native';
import React, { useCallback, useEffect, useRef, useState } from 'react';
import { ActivityIndicator, FlatList, Platform, ScrollView, StyleSheet, Text, TextInput, TouchableOpacity, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { WordFitText } from '../../../components/WordFitText';
import { FolderCard } from '../../../components/FolderCard';
import { IconPicker } from '../../../components/IconPicker';
import { BottomSheet } from '../../../components/ui/BottomSheet';
import { SprigLogo } from '../../../components/SprigLogo';
import { Button } from '../../../components/ui/Button';
import { useConfirm } from '../../../components/ui/ConfirmDialog';
import { Input } from '../../../components/ui/Input';
import { useToast } from '../../../components/ui/Toast';
import * as FileSystem from 'expo-file-system/legacy';
import { importApkg } from '../../../utils/AnkiImport';
import { plural } from '../../../utils/AppLanguage';
import { parseFlashcardsText } from '../../../utils/CsvParser';
import { importSprigDeck, isSprigFileName } from '../../../utils/SprigDeck';
import { countDueCards, createEmptyDeck, Deck, deleteDeck, getCachedData, deleteFolder, Folder, getDecks, getExamPlan, getFolders, importCsvToDeck, saveFolder, updateDeck, updateFolder } from '../../../utils/Storage';

export default function DecksScreen() {
  const router = useRouter();
  const insets = useSafeAreaInsets();
  const { width: windowWidth, split, listWidth } = useAdaptiveLayout();
  // Wide windows: deck list on the left, the selected deck on the right.
  // Phones and narrow windows: the grid, and a tap pushes the deck screen.
  const [selectedDeckId, setSelectedDeckId] = useState<string | null>(null);
  // The detail pane isn't the screen's main scroll view, so it pads for the
  // transparent navigation bar itself
  const headerHeight = useNavBarHeight();
  // Two columns on phones, more as the window grows; in the split, what fits the list pane
  const columns = split ? gridColumns(listWidth, 170, 1, 2) : gridColumns(windowWidth, 190, 2);
  const { showToast } = useToast();
  const confirm = useConfirm();
  const { t } = useLanguage();

  const [decks, setDecks] = useState<Deck[]>([]);
  const [folders, setFolders] = useState<Folder[]>([]);
  const [currentFolderId, setCurrentFolderId] = useState<string | null>(null);
  const [searchQuery, setSearchQuery] = useState('');

  // Tapping the tab in the navbar pops folder navigation back to the root
  useTabPressReset(() => {
    setCurrentFolderId(null);
    setSearchQuery('');
  });
  const [showPaste, setShowPaste] = useState(false);
  const [pasteText, setPasteText] = useState('');

  const [importModalVisible, setImportModalVisible] = useState(false);
  // Home's "Create New Deck" lands here with ?create=1: open the sheet straight away.
  const { create } = useLocalSearchParams<{ create?: string }>();
  // Open while rendering (React's "adjust state when a prop changes"
  // pattern); the effect below only clears the param on the router.
  const [prevCreate, setPrevCreate] = useState<string | undefined>(undefined);
  if (create !== prevCreate) {
    setPrevCreate(create);
    if (create === '1') setImportModalVisible(true);
  }
  useEffect(() => {
    if (create === '1') {
      router.setParams({ create: undefined });
    }
  }, [create]); // eslint-disable-line react-hooks/exhaustive-deps
  const [newFolderModalVisible, setNewFolderModalVisible] = useState(false);
  const [editDeckModalVisible, setEditDeckModalVisible] = useState(false);

  const [boxName, setBoxName] = useState('');
  const [selectedIcon, setSelectedIcon] = useState('Book');
  const [newFolderName, setNewFolderName] = useState('');
  const [importing, setImporting] = useState(false);
  const [ankiProgress, setAnkiProgress] = useState<{ current: number; total: number } | null>(null);

  const [editingDeck, setEditingDeck] = useState<Deck | null>(null);
  const [editDeckName, setEditDeckName] = useState('');
  const [editDeckIcon, setEditDeckIcon] = useState('Book');
  const [editDeckFolderId, setEditDeckFolderId] = useState<string | null>(null);

  const [editingFolder, setEditingFolder] = useState<Folder | null>(null);
  const [editFolderName, setEditFolderName] = useState('');

  const backgroundColor = useThemeColor({}, 'background');
  const textColor = useThemeColor({}, 'text');
  const mutedForeground = useThemeColor({}, 'mutedForeground');
  const secondaryBg = useThemeColor({}, 'secondary');
  const accentColor = useThemeColor({}, 'primary');
  const borderColor = useThemeColor({}, 'border');
  const primaryForeground = useThemeColor({}, 'primaryForeground');
  const successColor = useThemeColor({}, 'success');
  const warningColor = useThemeColor({}, 'warning');
  const dangerColor = useThemeColor({}, 'danger');

  // Deletion is deferred so the toast's "Undo" can still call it off; these
  // ids are in the database but must not appear in the list meanwhile.
  const pendingDeleteRef = useRef<Record<string, ReturnType<typeof setTimeout>>>({});
  const UNDO_WINDOW_MS = 5000;

  const loadData = useCallback(async () => {
    const [savedDecks, savedFolders] = await Promise.all([getDecks(), getFolders('deck')]);
    // A deck awaiting the undo window is still in the database. Without this
    // filter, leaving and re-entering the tab within those seconds brings it
    // back into the list, and it then vanishes when the timer fires.
    setDecks(savedDecks.filter(d => d.type === 'csv' && !pendingDeleteRef.current[d.id]));
    setFolders(savedFolders);
  }, []);

  useFocusEffect(
    useCallback(() => {
      loadData();
    }, [loadData])
  );

  // A double tap on "Create" used to create the deck (or folder) twice
  const creatingRef = useRef(false);

  const handleCreateDeck = async () => {
    if (!boxName.trim() || creatingRef.current) return;
    creatingRef.current = true;

    try {
      await createEmptyDeck(boxName, selectedIcon, currentFolderId);
      setImportModalVisible(false);
      setBoxName('');
      setSelectedIcon('Book');
      loadData();
      showToast({ message: t('deckCreated').replace('{name}', boxName), type: 'success' });
    } catch (e) {
      console.error('Error creating deck:', e);
      showToast({ message: t('error'), type: 'error' });
    } finally {
      creatingRef.current = false;
    }
  };

  const handleImportFile = async () => {
    try {
      const result = await DocumentPicker.getDocumentAsync({
        // octet-stream/zip so shared .sprig decks are selectable too
        type: ['text/csv', 'text/comma-separated-values', 'text/tab-separated-values', 'application/vnd.ms-excel', 'text/plain', 'application/octet-stream', 'application/zip'],
        copyToCacheDirectory: true,
      });

      if (result.canceled || !result.assets || result.assets.length === 0) return;

      const asset = result.assets[0];
      const fallbackName = asset.name?.replace(/\.[^/.]+$/, '') || t('decksDefaultImportedName');
      const name = boxName.trim() || fallbackName;

      setImporting(true);

      if (isSprigFileName(asset.name)) {
        const res = await importSprigDeck(asset.uri, currentFolderId, boxName.trim() || undefined);
        setImportModalVisible(false);
        setBoxName('');
        setSelectedIcon('Book');
        loadData();
        showToast({ message: t('layoutDeckImported').replace('{name}', res.deck.name).replace('{cards}', plural(t, res.cardCount, 'cardsCountOne', 'deckDetailsCardsCount')), type: 'success' });
        return;
      }

      const newDeck = await createEmptyDeck(name, selectedIcon, currentFolderId);
      await importCsvToDeck(newDeck.id, asset.uri);
      // A file without question/answer pairs (a PDF, a spreadsheet saved in
      // another format) used to leave an empty deck behind under a
      // "Deck created" message. Remove it and say what went wrong.
      if (((await getCachedData<unknown[]>(newDeck.id))?.length ?? 0) === 0) {
        await deleteDeck(newDeck.id);
        showToast({ message: t('deckDetailsNoImportPairs'), type: 'warning' });
        return;
      }

      setImportModalVisible(false);
      setBoxName('');
      setSelectedIcon('Book');
      loadData();
      showToast({ message: t('deckCreated').replace('{name}', name), type: 'success' });
    } catch (e: any) {
      console.error('Error importing file:', e);
      showToast({
        message: e?.message === 'not-sprig' ? t('decksNotSprigFile') : t('error'),
        type: 'error',
      });
    } finally {
      setImporting(false);
    }
  };

  const handleImportAnki = async () => {
    try {
      const result = await DocumentPicker.getDocumentAsync({
        // .apkg has no registered MIME type — accept anything, validate below
        type: '*/*',
        copyToCacheDirectory: true,
      });
      if (result.canceled || !result.assets || result.assets.length === 0) return;

      const asset = result.assets[0];
      if (!/\.(apkg|colpkg)$/i.test(asset.name || '')) {
        showToast({ message: t('decksPickAnkiFile'), type: 'warning' });
        return;
      }

      const fallbackName = asset.name.replace(/\.(apkg|colpkg)$/i, '') || t('decksDefaultAnkiName');
      const name = boxName.trim() || fallbackName;

      setImporting(true);
      setAnkiProgress(null);
      const res = await importApkg(asset.uri, name, selectedIcon, currentFolderId, (current, total) => setAnkiProgress({ current, total }));

      setImportModalVisible(false);
      setBoxName('');
      setSelectedIcon('Book');
      loadData();
      const summary = plural(t, res.cardCount, 'cardsCountOne', 'deckDetailsCardsCount')
        + (res.imageCount > 0 ? ` · ${plural(t, res.imageCount, 'imagesCountOne', 'imagesCountMany')}` : '');
      showToast({
        message: t('layoutDeckImported').replace('{name}', name).replace('{cards}', summary),
        type: 'success',
      });
    } catch (e: any) {
      console.error('Error importing apkg:', e);
      const message =
        e?.message === 'new-format'
          ? t('decksAnkiNewFormat')
          : e?.message === 'empty'
            ? t('decksAnkiEmpty')
            : t('decksAnkiFailed');
      showToast({ message, type: 'error' });
    } finally {
      setImporting(false);
      setAnkiProgress(null);
    }
  };

  const handleImportPasted = async () => {
    const text = pasteText.trim();
    if (!text) return;
    const parsed = parseFlashcardsText(text);
    if (parsed.length === 0) {
      showToast({ message: t('decksNoPastedPairs'), type: 'warning' });
      return;
    }
    setImporting(true);
    try {
      const name = boxName.trim() || t('decksDefaultPastedName');
      const tmp = `${FileSystem.cacheDirectory}pasted_${Date.now()}.csv`;
      await FileSystem.writeAsStringAsync(tmp, text);
      const newDeck = await createEmptyDeck(name, selectedIcon, currentFolderId);
      await importCsvToDeck(newDeck.id, tmp);
      await FileSystem.deleteAsync(tmp, { idempotent: true }).catch(() => { });

      setImportModalVisible(false);
      setBoxName('');
      setSelectedIcon('Book');
      setPasteText('');
      setShowPaste(false);
      loadData();
      showToast({ message: t('decksCreatedWithCards').replace('{name}', name).replace('{cards}', plural(t, parsed.length, 'cardsCountOne', 'deckDetailsCardsCount')), type: 'success' });
    } catch (e) {
      console.error('Error importing pasted cards:', e);
      showToast({ message: t('error'), type: 'error' });
    } finally {
      setImporting(false);
    }
  };

  const handleCreateFolder = async () => {
    if (!newFolderName.trim() || creatingRef.current) return;
    creatingRef.current = true;
    try {
      await saveFolder(newFolderName, currentFolderId, 'deck');
      setNewFolderName('');
      setNewFolderModalVisible(false);
      loadData();
      showToast({ message: t('folderCreated').replace('{name}', newFolderName), type: 'success' });
    } catch (e) {
      console.error('Error creating folder:', e);
      showToast({ message: t('error'), type: 'error' });
    } finally {
      creatingRef.current = false;
    }
  };

  // Deletion is a two-step safety net: confirm, then hold off the real DB
  // write for a few seconds so an "Undo" tap on the toast can still save it.
  // Deck content (cards + years of SRS history) is the most expensive thing
  // in the app to lose, so this gets a second line of defense beyond the
  // confirm dialog.

  const handleDelete = async (id: string, name: string) => {
    const ok = await confirm({
      title: t('deleteDeck'),
      message: t('deleteDeckMessage').replace('{name}', name),
      confirmText: t('delete'),
      cancelText: t('cancel'),
      destructive: true,
    });
    if (!ok) return;

    setDecks(prev => prev.filter(d => d.id !== id));

    showToast({
      message: t('deckDeleted').replace('{name}', name),
      type: 'info',
      duration: UNDO_WINDOW_MS,
      action: {
        label: t('undo'),
        onPress: () => {
          const timer = pendingDeleteRef.current[id];
          if (timer) {
            clearTimeout(timer);
            delete pendingDeleteRef.current[id];
          }
          // Re-read rather than splicing the snapshot back in, so the deck
          // returns in its proper sort position with fresh counts.
          loadData();
        },
      },
    });

    pendingDeleteRef.current[id] = setTimeout(async () => {
      try {
        await deleteDeck(id);
      } catch (e) {
        console.error('Error deleting deck:', e);
      } finally {
        delete pendingDeleteRef.current[id];
      }
    }, UNDO_WINDOW_MS);
  };

  const handleDeleteFolder = async (id: string, name: string) => {
    const ok = await confirm({
      title: t('deleteFolder'),
      message: t('deleteFolderMessage').replace('{name}', name),
      confirmText: t('delete'),
      cancelText: t('cancel'),
      destructive: true,
    });
    if (!ok) return;
    await deleteFolder(id);
    loadData();
    showToast({ message: t('folderDeleted').replace('{name}', name), type: 'info' });
  };

  const handleOpenFolderMenu = (folder: Folder) => {
    setEditingFolder(folder);
    setEditFolderName(folder.name);
  };

  const handleSaveEditFolder = async () => {
    if (!editingFolder || !editFolderName.trim()) return;
    try {
      await updateFolder(editingFolder.id, editFolderName.trim());
      setEditingFolder(null);
      loadData();
      showToast({ message: t('folderRenamed').replace('{name}', editFolderName.trim()), type: 'success' });
    } catch (e) {
      console.error('Error renaming folder:', e);
      showToast({ message: t('error'), type: 'error' });
    }
  };

  const handleEditDeck = (deck: Deck) => {
    setEditingDeck(deck);
    setEditDeckName(deck.name);
    setEditDeckIcon(deck.icon);
    setEditDeckFolderId(deck.folderId || null);
    setEditDeckModalVisible(true);
  };

  const handleSaveEditDeck = async () => {
    if (!editingDeck || !editDeckName.trim()) return;
    
    try {
      await updateDeck(editingDeck.id, editDeckName, editDeckIcon, editDeckFolderId);
      setEditDeckModalVisible(false);
      setEditingDeck(null);
      loadData();
      showToast({ message: t('decksDeckUpdated'), type: 'success' });
    } catch (e: any) {
      console.error('Error updating deck:', e);
      showToast({ message: e?.message || t('error'), type: 'error' });
    }
  };

  const renderDeckItem = (item: Deck) => {
    const IconComponent = (Icons as any)[item.icon] || Icons.Book;
    const learnedCount = item.learnedIndices?.length || 0;
    const totalCount = item.totalCards || 0;
    const progress = totalCount > 0 ? (learnedCount / totalCount) * 100 : 0;

    // Due today plus never-reviewed cards
    const dueCount = countDueCards(item);

    return (
      <TouchableOpacity
        // Selected in the split: a quiet ink tint, no frame (design rules)
        style={[styles.deckCard, { backgroundColor: split && item.id === shownDeckId ? accentColor + '1F' : secondaryBg }]}
        activeOpacity={0.8}
        accessibilityState={split ? { selected: item.id === shownDeckId } : undefined}
        onPress={() => split ? setSelectedDeckId(item.id) : router.push({ pathname: '/deck-details', params: { id: item.id } })}
        onLongPress={() => handleEditDeck(item)}
        accessibilityRole="button"
        accessibilityLabel={[item.name, plural(t, totalCount, 'cardsCountOne', 'deckDetailsCardsCount'), dueCount > 0 ? t('homeDueCount').replace('{n}', String(dueCount)) : null].filter(Boolean).join(', ')}
      >
        <View style={styles.cardHeaderAction}>
          <View style={[styles.deckIconContainer, { backgroundColor: accentColor + '10' }]}>
            <IconComponent size={28} color={accentColor} strokeWidth={2.5} />
          </View>
          <View style={{ flexDirection: 'row', alignItems: 'center' }}>
            <TouchableOpacity
              style={styles.deleteButtonContainer}
              onPress={() => handleEditDeck(item)}
              activeOpacity={0.5}
              hitSlop={6}
              accessibilityLabel={t('a11yOptionsFor').replace('{name}', item.name)}
              accessibilityRole="button"
            >
              <MoreVertical size={16} color={mutedForeground} />
            </TouchableOpacity>
            <TouchableOpacity
              style={styles.deleteButtonContainer}
              onPress={() => handleDelete(item.id, item.name)}
              activeOpacity={0.5}
              hitSlop={6}
              accessibilityLabel={t('a11yDeleteItem').replace('{name}', item.name)}
              accessibilityRole="button"
            >
              <Trash2 size={16} color={mutedForeground} />
            </TouchableOpacity>
          </View>
        </View>

        <View style={styles.cardTop}>
          <View style={[styles.countBadge, { backgroundColor: backgroundColor }]}>
            <Text style={[styles.countText, { color: textColor }]}>{totalCount}</Text>
            <Text style={[styles.countLabel, { color: mutedForeground }]}>{t('cards')}</Text>
          </View>
          {dueCount > 0 && (
            <View style={[styles.dueBadge, { backgroundColor: dangerColor + '1F' }]}>
              <Text style={[styles.dueText, { color: dangerColor }]}>{t('homeDueCount').replace('{n}', String(dueCount))}</Text>
            </View>
          )}
          {(() => {
            const plan = getExamPlan(item);
            if (!plan || plan.daysLeft < 0) return null;
            const examColor = plan.daysLeft <= 3 ? dangerColor : warningColor;
            return (
              <View style={[styles.dueBadge, { backgroundColor: examColor + '1F', flexDirection: 'row', alignItems: 'center', gap: 4 }]}>
                {plan.daysLeft > 0 && <CalendarDays size={11} color={examColor} strokeWidth={2.5} />}
                <Text style={[styles.dueText, { color: examColor }]}>
                  {plan.daysLeft === 0 ? t('decksExamToday') : t('decksExamDaysLeft').replace('{n}', String(plan.daysLeft))}
                </Text>
              </View>
            );
          })()}
        </View>

        <View style={styles.cardBottom}>
          <WordFitText style={[styles.deckName, { color: textColor }]} numberOfLines={2}>{item.name}</WordFitText>

          <View style={styles.progressSection}>
            <View style={styles.progressInfo}>
              <Text style={[styles.progressLabel, { color: mutedForeground }]}>{t('mastery')}</Text>
              <Text style={[styles.progressPercent, { color: textColor }]}>
                {Math.round(progress)}%
              </Text>
            </View>
            <View style={[styles.progressBarBg, { backgroundColor: accentColor + '10' }]}>
              <View
                style={[
                  styles.progressBarFill,
                  {
                    width: `${progress}%`,
                    // Quiet ink until everything is learned; the traffic-light
                    // scale made a fresh deck shout "0%" in red
                    backgroundColor: progress >= 100 ? successColor : accentColor
                  }
                ]}
              />
            </View>
          </View>
        </View>
      </TouchableOpacity>
    );
  };

  const renderFolderItem = (item: Folder) => (
    <FolderCard
      name={item.name}
      onOpen={() => setCurrentFolderId(item.id)}
      onMenu={() => handleOpenFolderMenu(item)}
    />
  );

  // With an active search, look across all folders; otherwise browse the current folder
  const query = searchQuery.trim().toLowerCase();
  const searching = query.length > 0;
  const currentFolders = searching
    ? folders.filter(f => f.name.toLowerCase().includes(query))
    : folders.filter(f => (f.parentId || null) === currentFolderId);
  const currentDecks = searching
    ? decks.filter(d => d.name.toLowerCase().includes(query))
    : decks.filter(d => (d.folderId || null) === currentFolderId);
  // In the split, show the tapped deck, else the first one in view
  const shownDeckId = split
    ? (selectedDeckId && decks.some(d => d.id === selectedDeckId) ? selectedDeckId : currentDecks[0]?.id ?? null)
    : null;
  const combinedData = [...currentFolders.map(f => ({ ...f, isFolder: true })), ...currentDecks.map(d => ({ ...d, isFolder: false }))];

  const folderPath = [];
  let tempId = currentFolderId;
  while (tempId) {
    const f = folders.find(folder => folder.id === tempId);
    if (f) {
      folderPath.unshift(f);
      tempId = f.parentId;
    } else break;
  }

  return (
    // The list is the screen's first view so the native large title tracks
    // it and collapses on scroll; on wide windows the deck details sit
    // beside it as a second pane
    <>
      <Stack.Screen
        options={{
          title: t('myDecks'),
          // Native search field in the navigation bar on iOS; Android keeps
          // the search bar in the content below
          headerSearchBarOptions: Platform.OS === 'ios' ? {
            placeholder: t('decksSearchPlaceholder'),
            onChangeText: e => setSearchQuery(e.nativeEvent.text),
            onCancelButtonPress: () => setSearchQuery(''),
            hideWhenScrolling: false,
          } : undefined,
          headerRight: () => (
            <View style={styles.headerButtons}>
              <TouchableOpacity onPress={() => setNewFolderModalVisible(true)} hitSlop={8} accessibilityLabel={t('a11yNewFolder')} accessibilityRole="button">
                <FolderPlus size={22} color={textColor} strokeWidth={2} />
              </TouchableOpacity>
              <TouchableOpacity onPress={() => setImportModalVisible(true)} hitSlop={8} accessibilityLabel={t('a11yCreateNewDeck')} accessibilityRole="button">
                <Plus size={24} color={textColor} strokeWidth={2} />
              </TouchableOpacity>
            </View>
          ),
        }}
      />

      <FlatList
        style={split ? [styles.listPane, { width: listWidth, borderRightColor: borderColor }] : styles.fill}
        // numColumns can't change on a mounted list; remount when the
        // window gets wider or narrower (rotation, split view, foldable)
        key={`cols-${columns}`}
        data={combinedData}
        renderItem={({ item }) => (
          <View style={{ width: `${100 / columns}%` }}>
            {item.isFolder ? renderFolderItem(item as any) : renderDeckItem(item as any)}
          </View>
        )}
        keyExtractor={(item) => item.id}
        numColumns={columns}
        ListHeaderComponent={
          <View>
      {Platform.OS !== 'ios' && (
      <View style={[styles.searchBar, { backgroundColor: secondaryBg }]}>
        <Search size={18} color={mutedForeground} />
        <TextInput
          style={[styles.searchInput, { color: textColor }]}
          placeholder={t('decksSearchPlaceholder')}
          placeholderTextColor={mutedForeground}
          value={searchQuery}
          onChangeText={setSearchQuery}
          returnKeyType="search"
          autoCorrect={false}
        />
        {searchQuery.length > 0 && (
          <TouchableOpacity onPress={() => setSearchQuery('')} hitSlop={8} accessibilityLabel={t('a11yClearSearch')} accessibilityRole="button">
            <X size={18} color={mutedForeground} />
          </TouchableOpacity>
        )}
      </View>
      )}

      {!searching && folderPath.length > 0 && (
        <View style={styles.breadcrumb}>
          <TouchableOpacity accessibilityRole="button" onPress={() => setCurrentFolderId(null)}>
            <Text style={[styles.breadcrumbText, { color: mutedForeground }]}>{t('root')}</Text>
          </TouchableOpacity>
          {folderPath.map((f, i) => (
            <View key={f.id} style={{ flexDirection: 'row', alignItems: 'center' }}>
              <ChevronRight size={14} color={mutedForeground} />
              <TouchableOpacity
                accessibilityRole="button"
                onPress={() => setCurrentFolderId(f.id)}
                disabled={i === folderPath.length - 1}
              >
                <Text style={[
                  styles.breadcrumbText,
                  { color: i === folderPath.length - 1 ? textColor : mutedForeground, fontWeight: i === folderPath.length - 1 ? '800' : '600' }
                ]}>{f.name}</Text>
              </TouchableOpacity>
            </View>
          ))}
        </View>
      )}
          </View>
        }
        // Scrolls under the transparent navigation bar; the large title collapses
        contentInsetAdjustmentBehavior="automatic"
        contentContainerStyle={[styles.listContent, gridColumn, { paddingBottom: insets.bottom + 24 }]}
        showsVerticalScrollIndicator={false}
        initialNumToRender={8}
        maxToRenderPerBatch={8}
        windowSize={7}
        removeClippedSubviews={true}
        ListEmptyComponent={
          searching ? (
            <View style={styles.emptyContainer}>
              <View style={[styles.emptyIcon, { backgroundColor: secondaryBg }]}>
                <Search size={48} color={accentColor} strokeWidth={2.5} />
              </View>
              <Text style={[styles.emptyTitle, { color: textColor }]}>{t('decksNoResultsTitle')}</Text>
              <Text style={[styles.emptyText, { color: mutedForeground }]}>
                {t('decksNoResultsText').replace('{query}', searchQuery.trim())}
              </Text>
            </View>
          ) : (
            <View style={styles.emptyContainer}>
              <View style={{ marginBottom: 24 }}>
                <SprigLogo size={108} />
              </View>
              <Text style={[styles.emptyTitle, { color: textColor }]}>{currentFolderId ? t('decksFolderEmptyTitle') : t('homePlantFirstDeckTitle')}</Text>
              <Text style={[styles.emptyText, { color: mutedForeground }]}>
                {currentFolderId ? t('decksFolderEmptyText') : t('decksImportCsvText')}
              </Text>
              <Button
                title={t('homeCreateNewDeck')}
                onPress={() => setImportModalVisible(true)}
                style={styles.emptyButton}
              />
            </View>
          )
        }
      />

      {split && (
        <View style={[styles.detailPane, { left: listWidth }]}>
          {shownDeckId ? (
            // key: a fresh detail pane per deck (scroll position, filters)
            <DeckDetailsView key={shownDeckId} id={shownDeckId} embedded topInset={headerHeight} />
          ) : (
            <View style={[styles.fill, styles.splitEmpty]}>
              <SprigLogo size={72} />
              <Text style={[styles.emptyText, { color: mutedForeground }]}>{t('decksImportCsvText')}</Text>
            </View>
          )}
        </View>
      )}

      {/* New Folder Modal */}
      <BottomSheet
        visible={newFolderModalVisible}
        onClose={() => setNewFolderModalVisible(false)}
        sheetStyle={[styles.modalContent, { backgroundColor, paddingBottom: Math.max(insets.bottom, 24) }]}
      >
              <View style={styles.modalHeader}>
                <Text style={[styles.modalTitle, { color: textColor }]}>{t('newFolder')}</Text>
                <TouchableOpacity onPress={() => setNewFolderModalVisible(false)} accessibilityLabel={t('close')} accessibilityRole="button">
                  <X size={20} color={textColor} />
                </TouchableOpacity>
              </View>
              <Input
                label={t('folderName')}
                value={newFolderName}
                onChangeText={setNewFolderName}
                placeholder={t('folderPlaceholder')}
              />
              <Button
                title={t('createFolder')}
                onPress={handleCreateFolder}
                style={{ marginTop: 24 }}
              />
      </BottomSheet>

      {/* Import Deck Modal */}
      <BottomSheet
        visible={importModalVisible}
        onClose={() => setImportModalVisible(false)}
        sheetStyle={[styles.modalContent, { backgroundColor, paddingBottom: Math.max(insets.bottom, 24) }]}
      >
              <View style={styles.modalHeader}>
                <Text style={[styles.modalTitle, { color: textColor }]}>
                  {t('decksNewDeckTitle')}
                </Text>
                <TouchableOpacity onPress={() => {
                  setImportModalVisible(false);
                }} accessibilityLabel={t('close')} accessibilityRole="button">
                  <X size={20} color={textColor} />
                </TouchableOpacity>
              </View>

              <ScrollView showsVerticalScrollIndicator={false} contentContainerStyle={styles.formScroll}>
                <View style={styles.formSection}>
                  <Input
                    label={t('decksDeckName')}
                    value={boxName}
                    onChangeText={setBoxName}
                    placeholder={t('decksDeckNamePlaceholder')}
                  />

                  <Text style={[styles.sectionLabel, { color: textColor }]}>{t('pickAnIcon')}</Text>
                  <IconPicker selectedIcon={selectedIcon} onSelect={setSelectedIcon} />

                  <TouchableOpacity
                    accessibilityRole="button"
                    style={[styles.importZone, { borderColor: accentColor, backgroundColor: secondaryBg }]}
                    onPress={handleImportFile}
                    activeOpacity={0.8}
                    disabled={importing}
                  >
                    {importing ? (
                      <ActivityIndicator color={accentColor} />
                    ) : (
                      <FileUp size={22} color={accentColor} strokeWidth={2.5} />
                    )}
                    <View style={{ flex: 1 }}>
                      <Text style={[styles.pickText, { color: textColor, fontSize: 15 }]}>
                        {importing ? t('decksImporting') : t('decksImportFile')}
                      </Text>
                      <Text style={[styles.pickSub, { color: mutedForeground }]}>
                        {t('decksImportFileSub')}
                      </Text>
                    </View>
                  </TouchableOpacity>

                  <TouchableOpacity
                    style={[styles.importZone, { borderColor: accentColor, backgroundColor: secondaryBg }]}
                    onPress={handleImportAnki}
                    activeOpacity={0.8}
                    disabled={importing}
                    accessibilityLabel={t('a11yImportAnkiDeck')}
                    accessibilityRole="button"
                  >
                    {importing ? (
                      <ActivityIndicator color={accentColor} />
                    ) : (
                      <Package size={22} color={accentColor} strokeWidth={2.5} />
                    )}
                    <View style={{ flex: 1 }}>
                      <Text style={[styles.pickText, { color: textColor, fontSize: 15 }]}>
                        {importing
                          ? (ankiProgress ? t('decksImportAnkiProgress').replace('{current}', String(ankiProgress.current)).replace('{total}', String(ankiProgress.total)) : t('decksImporting'))
                          : t('decksImportAnki')}
                      </Text>
                      {importing && ankiProgress ? (
                        <View style={[styles.progressBarBg, { backgroundColor: accentColor + '15', marginTop: 6 }]}>
                          <View style={[styles.progressBarFill, { width: `${Math.min(100, (ankiProgress.current / ankiProgress.total) * 100)}%`, backgroundColor: accentColor }]} />
                        </View>
                      ) : (
                        <Text style={[styles.pickSub, { color: mutedForeground }]}>
                          {t('decksImportAnkiSub')}
                        </Text>
                      )}
                    </View>
                  </TouchableOpacity>

                  <TouchableOpacity
                    style={[styles.importZone, { borderColor: accentColor, backgroundColor: secondaryBg }]}
                    onPress={() => setShowPaste(p => !p)}
                    activeOpacity={0.8}
                    accessibilityLabel={t('a11yPasteCardsAsText')}
                    accessibilityRole="button"
                  >
                    <ClipboardPaste size={22} color={accentColor} strokeWidth={2.5} />
                    <View style={{ flex: 1 }}>
                      <Text style={[styles.pickText, { color: textColor, fontSize: 15 }]}>{t('decksPasteCards')}</Text>
                      <Text style={[styles.pickSub, { color: mutedForeground }]}>
                        {t('decksPasteCardsSub')}
                      </Text>
                    </View>
                  </TouchableOpacity>

                  {showPaste && (
                    <>
                      <TextInput
                        style={[styles.pasteInput, { color: textColor, backgroundColor: secondaryBg, borderColor: accentColor + '40' }]}
                        value={pasteText}
                        onChangeText={setPasteText}
                        placeholder={t('decksPastePlaceholder')}
                        placeholderTextColor={mutedForeground}
                        multiline
                        autoCorrect={false}
                        accessibilityLabel={t('a11yPastedCardsText')}
                      />
                      <Button
                        title={importing ? t('decksImportingEllipsis') : t('decksImportPastedCards')}
                        onPress={handleImportPasted}
                        disabled={importing || pasteText.trim().length === 0}
                        style={{ height: 52 }}
                      />
                    </>
                  )}

                  <Button
                    title={t('decksStartBuilding')}
                    onPress={handleCreateDeck}
                    style={styles.saveButton}
                  />
                </View>
              </ScrollView>
      </BottomSheet>

      {/* Edit Deck Modal */}
      <BottomSheet
        visible={editDeckModalVisible}
        onClose={() => setEditDeckModalVisible(false)}
        sheetStyle={[styles.modalContent, { backgroundColor, paddingBottom: Math.max(insets.bottom, 24) }]}
      >
              <View style={styles.modalHeader}>
                <Text style={[styles.modalTitle, { color: textColor }]}>
                  {t('decksEditDeckTitle')}
                </Text>
                <TouchableOpacity onPress={() => setEditDeckModalVisible(false)} accessibilityLabel={t('close')} accessibilityRole="button">
                  <X size={20} color={textColor} />
                </TouchableOpacity>
              </View>

              <ScrollView showsVerticalScrollIndicator={false} contentContainerStyle={styles.formScroll}>
                <View style={styles.formSection}>
                  <Input
                    label={t('decksDeckName')}
                    value={editDeckName}
                    onChangeText={setEditDeckName}
                    placeholder={t('decksDeckNamePlaceholder')}
                  />

                  <Text style={[styles.sectionLabel, { color: textColor }]}>{t('pickAnIcon')}</Text>
                  <IconPicker selectedIcon={editDeckIcon} onSelect={setEditDeckIcon} />

                  <Text style={[styles.sectionLabel, { color: textColor, marginTop: 16 }]}>{t('moveToFolder')}</Text>
                  <ScrollView horizontal showsHorizontalScrollIndicator={false} style={styles.folderPickerContainer}>
                    <TouchableOpacity
                      accessibilityRole="button"
                      accessibilityState={{ selected: editDeckFolderId === null }}
                      style={[
                        styles.folderChip,
                        { backgroundColor: editDeckFolderId === null ? accentColor : secondaryBg }
                      ]}
                      onPress={() => setEditDeckFolderId(null)}
                    >
                      <Text style={[
                        styles.folderChipText,
                        { color: editDeckFolderId === null ? primaryForeground : textColor }
                      ]}>
                        {t('root')}
                      </Text>
                    </TouchableOpacity>
                    {folders.map((folder) => (
                      <TouchableOpacity
                        accessibilityRole="button"
                        key={folder.id}
                        accessibilityState={{ selected: editDeckFolderId === folder.id }}
                        style={[
                          styles.folderChip,
                          { backgroundColor: editDeckFolderId === folder.id ? accentColor : secondaryBg }
                        ]}
                        onPress={() => setEditDeckFolderId(folder.id)}
                      >
                        <FolderIcon size={14} color={editDeckFolderId === folder.id ? primaryForeground : textColor} />
                        <Text style={[
                          styles.folderChipText,
                          { color: editDeckFolderId === folder.id ? primaryForeground : textColor }
                        ]}>
                          {folder.name}
                        </Text>
                      </TouchableOpacity>
                    ))}
                  </ScrollView>

                  <Button
                    title={t('saveChanges')}
                    onPress={handleSaveEditDeck}
                    style={styles.saveButton}
                  />
                </View>
              </ScrollView>
      </BottomSheet>

      {/* Folder Options (rename / delete) */}
      <BottomSheet
        visible={editingFolder !== null}
        onClose={() => setEditingFolder(null)}
        sheetStyle={[styles.modalContent, { backgroundColor, paddingBottom: Math.max(insets.bottom, 24) }]}
      >
              <View style={styles.modalHeader}>
                <Text style={[styles.modalTitle, { color: textColor }]}>
                  {t('renameFolderTitle')}
                </Text>
                <TouchableOpacity onPress={() => setEditingFolder(null)} accessibilityLabel={t('close')} accessibilityRole="button">
                  <X size={20} color={textColor} />
                </TouchableOpacity>
              </View>
              <Input
                label={t('folderName')}
                value={editFolderName}
                onChangeText={setEditFolderName}
                placeholder={t('folderPlaceholder')}
              />
              <Button
                title={t('saveChanges')}
                onPress={handleSaveEditFolder}
                style={{ marginTop: 24 }}
              />
              <TouchableOpacity
                accessibilityRole="button"
                style={styles.deleteFolderRow}
                onPress={() => {
                  if (!editingFolder) return;
                  const { id, name } = editingFolder;
                  setEditingFolder(null);
                  handleDeleteFolder(id, name);
                }}
                activeOpacity={0.7}
              >
                <Trash2 size={16} color={dangerColor} />
                <Text style={[styles.deleteFolderText, { color: dangerColor }]}>{t('deleteFolder')}</Text>
              </TouchableOpacity>
      </BottomSheet>
    </>
  );
}

const styles = StyleSheet.create({
  container: {
    flex: 1,
  },
  fill: { flex: 1 },
  headerButtons: { flexDirection: 'row', alignItems: 'center', gap: 18, paddingHorizontal: 6 },
  splitRow: { flexDirection: 'row' },
  listPane: { position: 'absolute', top: 0, bottom: 0, left: 0, borderRightWidth: StyleSheet.hairlineWidth },
  detailPane: { position: 'absolute', top: 0, bottom: 0, right: 0 },
  splitEmpty: { alignItems: 'center', justifyContent: 'center', gap: 16, paddingHorizontal: 40 },
  header: {
    flexDirection: 'row',
    justifyContent: 'space-between',
    alignItems: 'center',
    paddingHorizontal: 24,
    paddingBottom: 20,
  },
  headerTitleContainer: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 12,
  },
  title: {
    fontSize: 32,
    fontWeight: '900',
    letterSpacing: -1,
  },
  summaryBadge: {
    paddingHorizontal: 10,
    paddingVertical: 4,
    borderRadius: 12,
    marginTop: 4,
  },
  subtitle: {
    fontSize: 12,
    fontWeight: '700',
    textTransform: 'uppercase',
    letterSpacing: 0.5,
  },
  addButton: {
    width: 48,
    height: 48,
    borderRadius: 16,
    alignItems: 'center',
    justifyContent: 'center',
    shadowColor: '#000',
    shadowOffset: { width: 0, height: 6 },
    shadowOpacity: 0.2,
    shadowRadius: 10,
    elevation: 6,
  },
  listContent: {
    paddingHorizontal: 16,
    paddingTop: 12,
    flexGrow: 1,
  },
  deckCard: {
    flex: 1,
    margin: 10,
    borderRadius: 28,
    padding: 24,
    minHeight: 190,
    position: 'relative',
    shadowColor: '#000',
    shadowOffset: { width: 0, height: 6 },
    shadowOpacity: 0.08,
    shadowRadius: 10,
    elevation: 4,
    borderWidth: 1,
    borderColor: 'rgba(0,0,0,0.03)',
  },
  cardHeaderAction: {
    flexDirection: 'row',
    justifyContent: 'space-between',
    alignItems: 'center',
    marginBottom: 12,
  },
  deleteButtonContainer: {
    width: 32,
    height: 32,
    borderRadius: 16,
    alignItems: 'center',
    justifyContent: 'center',
  },
  // Badges must wrap: with three of them (count, due, exam) a nowrap row's
  // min-content width would push the card past its half-screen column.
  cardTop: {
    flexDirection: 'row',
    flexWrap: 'wrap',
    justifyContent: 'flex-start',
    alignItems: 'center',
    gap: 6,
    marginBottom: 16,
  },
  deckIconContainer: {
    width: 52,
    height: 52,
    borderRadius: 14,
    alignItems: 'center',
    justifyContent: 'center',
  },
  countBadge: {
    paddingHorizontal: 8,
    paddingVertical: 4,
    borderRadius: 10,
    borderWidth: 1,
    borderColor: 'rgba(0,0,0,0.05)',
    flexDirection: 'row',
    alignItems: 'center',
    gap: 4,
  },
  countText: {
    fontSize: 11,
    fontWeight: '800',
  },
  countLabel: {
    fontSize: 9,
    fontWeight: '700',
    textTransform: 'uppercase',
  },
  dueBadge: {
    paddingHorizontal: 8,
    paddingVertical: 4,
    borderRadius: 10,
  },
  dueText: {
    fontSize: 10,
    fontWeight: '800',
  },
  cardBottom: {
    flex: 1,
    justifyContent: 'flex-end',
  },
  deckName: {
    fontSize: 17,
    fontWeight: '800',
    lineHeight: 22,
    marginBottom: 16,
    letterSpacing: -0.3,
  },
  progressSection: {
    width: '100%',
  },
  progressInfo: {
    flexDirection: 'row',
    justifyContent: 'space-between',
    alignItems: 'center',
    marginBottom: 6,
  },
  progressLabel: {
    fontSize: 10,
    fontWeight: '700',
    textTransform: 'uppercase',
    letterSpacing: 0.5,
  },
  progressPercent: {
    fontSize: 11,
    fontWeight: '900',
  },
  progressBarBg: {
    height: 6,
    width: '100%',
    borderRadius: 3,
    overflow: 'hidden',
  },
  progressBarFill: {
    height: '100%',
    borderRadius: 3,
  },
  breadcrumb: {
    flexDirection: 'row',
    alignItems: 'center',
    paddingHorizontal: 24,
    paddingBottom: 16,
    flexWrap: 'wrap',
  },
  breadcrumbText: {
    fontSize: 14,
    marginHorizontal: 4,
  },
  emptyContainer: {
    // Phone-width empty state: a full-width button on an iPad looks like a banner
    width: '100%',
    maxWidth: 480,
    alignSelf: 'center',
    flex: 1,
    alignItems: 'center',
    justifyContent: 'center',
    paddingHorizontal: 40,
    paddingVertical: 100,
  },
  emptyIcon: {
    width: 80,
    height: 80,
    borderRadius: 24,
    alignItems: 'center',
    justifyContent: 'center',
    marginBottom: 24,
    opacity: 0.8,
  },
  emptyTitle: {
    fontSize: 22,
    fontWeight: '800',
    marginBottom: 10,
    letterSpacing: -0.5,
  },
  emptyText: {
    fontSize: 15,
    textAlign: 'center',
    lineHeight: 22,
    marginBottom: 32,
  },
  emptyButton: {
    width: '100%',
    height: 52,
    borderRadius: 16,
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
    maxHeight: '90%',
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
  pickZone: {
    height: 200,
    borderWidth: 2,
    borderStyle: 'dashed',
    borderRadius: 28,
    alignItems: 'center',
    justifyContent: 'center',
    gap: 12,
  },
  pickIcon: {
    width: 64,
    height: 64,
    borderRadius: 32,
    alignItems: 'center',
    justifyContent: 'center',
    marginBottom: 8,
  },
  pickText: {
    fontSize: 18,
    fontWeight: '800',
  },
  pickSub: {
    fontSize: 13,
  },
  pasteInput: {
    borderRadius: 16,
    borderWidth: 1.5,
    padding: 14,
    minHeight: 110,
    fontSize: 14,
    fontWeight: '500',
    textAlignVertical: 'top',
  },
  importZone: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 14,
    padding: 16,
    borderRadius: 18,
    borderWidth: 1.5,
    borderStyle: 'dashed',
  },
  searchBar: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 10,
    marginHorizontal: 24,
    marginBottom: 16,
    paddingHorizontal: 16,
    height: 46,
    borderRadius: 16,
  },
  searchInput: {
    flex: 1,
    fontSize: 15,
    fontWeight: '500',
    height: '100%',
  },
  focusCard: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 14,
    marginHorizontal: 10,
    marginBottom: 12,
    padding: 16,
    borderRadius: 20,
  },
  todayCard: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 14,
    marginHorizontal: 10,
    marginBottom: 12,
    padding: 16,
    borderRadius: 20,
  },
  todayGo: {
    width: 40,
    height: 40,
    borderRadius: 20,
    alignItems: 'center',
    justifyContent: 'center',
  },
  focusIcon: {
    width: 44,
    height: 44,
    borderRadius: 14,
    alignItems: 'center',
    justifyContent: 'center',
  },
  focusTitle: {
    fontSize: 16,
    fontWeight: '900',
    letterSpacing: -0.3,
  },
  focusSub: {
    fontSize: 12,
    fontWeight: '600',
    opacity: 0.85,
    marginTop: 2,
  },
  statsBanner: {
    flexDirection: 'row',
    alignItems: 'center',
    marginHorizontal: 10,
    marginBottom: 8,
    padding: 16,
    borderRadius: 20,
    justifyContent: 'space-evenly',
  },
  statsBannerItem: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 12,
  },
  statsBannerIcon: {
    width: 40,
    height: 40,
    borderRadius: 12,
    alignItems: 'center',
    justifyContent: 'center',
  },
  statsBannerValue: {
    fontSize: 18,
    fontWeight: '900',
  },
  statsBannerLabel: {
    fontSize: 10,
    fontWeight: '700',
    textTransform: 'uppercase',
    letterSpacing: 0.5,
  },
  statsBannerDivider: {
    width: 1,
    height: 32,
  },
  formScroll: {
    paddingBottom: 20,
  },
  formSection: {
    gap: 20,
  },
  sectionLabel: {
    fontSize: 16,
    fontWeight: '800',
    marginBottom: -12,
  },
  pickedFileBadge: {
    flexDirection: 'row',
    alignItems: 'center',
    padding: 16,
    borderRadius: 16,
  },
  pickedFileName: {
    flex: 1,
    fontSize: 14,
    fontWeight: '700',
    marginLeft: 12,
  },
  saveButton: {
    marginTop: 12,
    height: 56,
    borderRadius: 18,
  },
  deleteFolderRow: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'center',
    gap: 8,
    marginTop: 16,
    paddingVertical: 14,
  },
  deleteFolderText: {
    fontSize: 15,
    fontWeight: '700',
  },
  folderPickerContainer: {
    flexDirection: 'row',
    gap: 8,
  },
  folderChip: {
    flexDirection: 'row',
    alignItems: 'center',
    paddingHorizontal: 16,
    paddingVertical: 10,
    borderRadius: 20,
    marginRight: 8,
    gap: 6,
  },
  folderChipText: {
    fontSize: 14,
    fontWeight: '600',
  },
});
