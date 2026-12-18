import { useLanguage } from '@/contexts/LanguageContext';
import { useThemeColor } from '@/hooks/use-theme-color';
import { getPdfPage, setPdfPage } from '@/utils/Storage';
import { useRouter } from 'expo-router';
import { Expand, FileText } from 'lucide-react-native';
import React, { useEffect, useRef, useState } from 'react';
import { ActivityIndicator, StyleSheet, Text, TouchableOpacity, View } from 'react-native';
import Pdf from 'react-native-pdf';

// Right-hand pane of the iPad library split: the selected PDF, readable in
// place, opening at the saved page and saving progress like the full reader.
export function PdfPreviewPane({ id, uri, name, topInset = 0 }: { id: string; uri: string; name: string; topInset?: number }) {
    const { t } = useLanguage();
    const router = useRouter();
    const background = useThemeColor({}, 'background');
    const secondary = useThemeColor({}, 'secondary');
    const text = useThemeColor({}, 'text');
    const muted = useThemeColor({}, 'mutedForeground');
    const [initialPage, setInitialPage] = useState<number | null>(null);
    const [page, setPage] = useState(1);
    const [total, setTotal] = useState(0);
    const saveTimer = useRef<ReturnType<typeof setTimeout> | null>(null);

    useEffect(() => {
        let cancelled = false;
        getPdfPage(id).then(p => { if (!cancelled) { setInitialPage(p); setPage(p); } }).catch(() => setInitialPage(1));
        return () => {
            cancelled = true;
            if (saveTimer.current) clearTimeout(saveTimer.current);
        };
    }, [id]);

    const onPageChanged = (p: number, n: number) => {
        setPage(p);
        setTotal(n);
        if (saveTimer.current) clearTimeout(saveTimer.current);
        saveTimer.current = setTimeout(() => { setPdfPage(id, p, n).catch(() => { }); }, 600);
    };

    return (
        <View style={[styles.container, { backgroundColor: background, paddingTop: topInset }]}>
            <View style={styles.bar}>
                <FileText size={18} color={muted} />
                <Text style={[styles.title, { color: text }]} numberOfLines={1} accessibilityRole="header">{name}</Text>
                {total > 0 && <Text style={[styles.pages, { color: muted }]}>{page} / {total}</Text>}
                <TouchableOpacity
                    style={[styles.open, { backgroundColor: secondary }]}
                    onPress={() => router.push({ pathname: '/pdf-view', params: { id, uri, name } })}
                    accessibilityRole="button"
                    accessibilityLabel={t('pdfOpenFullScreen')}
                    hitSlop={6}
                >
                    <Expand size={16} color={text} />
                </TouchableOpacity>
            </View>
            {initialPage === null ? (
                <View style={styles.center}><ActivityIndicator color={muted} /></View>
            ) : (
                <Pdf
                    key={id}
                    source={{ uri }}
                    page={initialPage}
                    style={[styles.pdf, { backgroundColor: secondary }]}
                    trustAllCerts={false}
                    spacing={8}
                    fitPolicy={0}
                    onLoadComplete={n => setTotal(n)}
                    onPageChanged={onPageChanged}
                    renderActivityIndicator={() => <ActivityIndicator color={muted} />}
                />
            )}
        </View>
    );
}

const styles = StyleSheet.create({
    container: { flex: 1 },
    bar: { flexDirection: 'row', alignItems: 'center', gap: 10, paddingHorizontal: 20, paddingVertical: 12 },
    title: { flex: 1, fontSize: 17, fontWeight: '700' },
    pages: { fontSize: 13, fontWeight: '600', fontVariant: ['tabular-nums'] },
    open: { width: 34, height: 34, borderRadius: 17, alignItems: 'center', justifyContent: 'center' },
    center: { flex: 1, alignItems: 'center', justifyContent: 'center' },
    pdf: { flex: 1 },
});
