import React, { useState } from 'react';
import { StyleProp, StyleSheet, Text, TextStyle } from 'react-native';

// Text that never splits a word across lines. iOS breaks a word that is too
// long for its line in the middle ("Pharmacolo-gy" without the hyphen); this
// checks the laid-out lines and steps the font down (to 75 % at most) until
// every line ends between words.
export function WordFitText({ style, numberOfLines, children }: {
  style: StyleProp<TextStyle>;
  numberOfLines?: number;
  children: string;
}) {
  const [scale, setScale] = useState(1);
  const base = StyleSheet.flatten(style) ?? {};
  const fontSize = base.fontSize ?? 17;
  const lineHeight = base.lineHeight;
  return (
    <Text
      style={[style, scale < 1 && { fontSize: fontSize * scale, lineHeight: lineHeight ? lineHeight * scale : undefined }]}
      numberOfLines={numberOfLines}
      onTextLayout={e => {
        const lines = e.nativeEvent.lines;
        const splitsWord = lines.some((line, i) =>
          i < lines.length - 1 && /\S$/.test(line.text) && /^\S/.test(lines[i + 1].text));
        if (splitsWord && scale > 0.75) setScale(s => Math.max(0.75, s - 0.05));
      }}
    >
      {children}
    </Text>
  );
}
