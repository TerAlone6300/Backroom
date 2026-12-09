#!/usr/bin/env python3
"""Checks the language files in app/src/main/assets/lang against each other and against the code.

  python3 tools/check_lang.py

Errors (exit code 1):
  - a key written twice in one .lang file
  - a key in a translation that en_US.lang does not have (usually a typo)
  - a key the Kotlin code asks for that en_US.lang does not have
  - an empty text in en_US.lang
  - %d / %s placeholders in a translation that differ from the English text
  - a language listed in languages.lang without its file
Warnings: keys no code uses, .lang files missing from languages.lang.
"""
import os, re, sys

ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), '..')
LANG = os.path.join(ROOT, 'app', 'src', 'main', 'assets', 'lang')
errors, warnings = [], []


def parse(path):
    """key -> text, like I18n.kt reads it; reports duplicates."""
    out = {}
    with open(path, encoding='utf-8-sig') as f:
        for n, raw in enumerate(f, 1):
            line = raw.rstrip('\r\n')
            if not line.strip() or line.lstrip().startswith('#') or '=' not in line:
                continue
            key, value = line.split('=', 1)
            key = key.strip()
            if key in out:
                errors.append(f'{os.path.basename(path)}:{n}: duplicate key "{key}"')
            out[key] = value.strip()
    return out


def placeholders(text):
    return sorted(re.findall(r'%(?!%)[-#+ 0,(]*\d*(?:\.\d+)?[a-zA-Z]', text))


files = sorted(f for f in os.listdir(LANG) if f.endswith('.lang'))
if 'en_US.lang' not in files or 'languages.lang' not in files:
    sys.exit('en_US.lang and languages.lang must exist in ' + LANG)

en = parse(os.path.join(LANG, 'en_US.lang'))
for k, v in en.items():
    if not v:
        errors.append(f'en_US.lang: key "{k}" has no text')

listed = parse(os.path.join(LANG, 'languages.lang'))
for code in listed:
    if code + '.lang' not in files:
        errors.append(f'languages.lang lists "{code}" but {code}.lang does not exist')
for f in files:
    if f not in ('en_US.lang', 'languages.lang') and f[:-5] not in listed:
        warnings.append(f'{f} is not listed in languages.lang, so the game will not offer it')

for f in files:
    if f in ('en_US.lang', 'languages.lang'):
        continue
    tr = parse(os.path.join(LANG, f))
    for k, v in tr.items():
        if k not in en:
            errors.append(f'{f}: key "{k}" is not in en_US.lang')
        elif v and placeholders(v) != placeholders(en[k]):
            errors.append(f'{f}: "{k}" has placeholders {placeholders(v)} but English has {placeholders(en[k])}')
    missing = [k for k in en if k not in tr]
    if missing:
        warnings.append(f'{f}: {len(missing)} keys are missing (the English text is shown for them)')
    empty = sum(1 for k, v in tr.items() if k in en and not v)
    print(f'{f}: {len(tr) - empty} of {len(en)} texts translated')

# the keys the code asks for: string literals shaped like prefix.some_key, comments removed first
prefixes = sorted({k.split('.')[0] for k in en})
shape = re.compile(r'"((?:%s)\.[a-z0-9_]+)"' % '|'.join(map(re.escape, prefixes)))
used = set()
for base, _, names in os.walk(ROOT):
    if any(p in base for p in ('/.git', '/build', '/node_modules')):
        continue
    for name in names:
        if not name.endswith('.kt'):
            continue
        path = os.path.join(base, name)
        src = open(path, encoding='utf-8').read()
        src = re.sub(r'/\*.*?\*/', '', src, flags=re.S)
        src = re.sub(r'(?<!:)//.*', '', src)
        for key in shape.findall(src):
            used.add(key)
            if key not in en:
                errors.append(f'{os.path.relpath(path, ROOT)}: the code asks for "{key}", which en_US.lang does not have')
unused = sorted(set(en) - used)
if unused:
    warnings.append(f'{len(unused)} keys in en_US.lang are not used by the code: ' + ', '.join(unused[:6]) + (' ...' if len(unused) > 6 else ''))

for w in warnings:
    print('warning:', w)
for e in errors:
    print('ERROR:', e)
print(f'{len(en)} keys, {len(errors)} errors, {len(warnings)} warnings')
sys.exit(1 if errors else 0)
