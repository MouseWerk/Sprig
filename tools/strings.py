#!/usr/bin/env python3
"""Converts the iOS string catalogue into resources/i18n/{en,de}.json.

tools/android_strings.json holds texts that only exist or read differently on
Android; they win over the iOS ones.  Usage: tools/strings.py [catalogue]
"""
import json, pathlib, sys
root = pathlib.Path(__file__).resolve().parent.parent
src = pathlib.Path(sys.argv[1]) if len(sys.argv) > 1 else pathlib.Path.home() / "git/Sprig-Swift/Sprig/Resources/Localizable.xcstrings"
cat = json.loads(src.read_text())["strings"]
own = json.loads((root / "tools/android_strings.json").read_text())
for lang in ("en", "de"):
    out = {}
    for key, entry in cat.items():
        unit = entry.get("localizations", {}).get(lang, {}).get("stringUnit")
        if unit: out[key] = unit["value"]
        elif lang == "de": print("no German text:", key)
    out.update({k: v[lang] for k, v in own.items()})
    (root / f"app/src/main/resources/i18n/{lang}.json").write_text(json.dumps(out, ensure_ascii=False, indent=0, sort_keys=True) + "\n")
    print(lang, len(out))
