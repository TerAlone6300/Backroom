#!/usr/bin/env python3
"""Lists the sound files the game looks for and which of them exist.

  python3 tools/check_audio.py

Files go in app/src/main/assets/audio/ (see docs/audio.md). A file that is missing is simply silent, so nothing here is an error;
files with a name the game never asks for are reported, because they are usually a typo.
"""
import os, re, glob, sys

ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), '..')
AUDIO = os.path.join(ROOT, 'app', 'src', 'main', 'assets', 'audio')
LEVELS = os.path.join(ROOT, 'app', 'src', 'main', 'java', 'core', 'levels')

# Levels whose ambient sound changes with the area (LevelSpec.ambient). Keep in step with the levels' ambient() overrides.
AREAS = {201: ['city', 'desert', 'coast'], 182: ['entrance', 'outdoor', 'floral', 'tropical', 'fungi', 'forest']}

consts = {}   # LV_HORTUS = 414 and friends: a few levels name their id
for f in glob.glob(os.path.join(ROOT, 'app', 'src', 'main', 'java', 'core', '*.kt')) + glob.glob(os.path.join(LEVELS, '*.kt')):
    for m in re.finditer(r'const val (LV_[A-Z0-9_]+)\s*=\s*(-?\d+)', open(f, encoding='utf-8').read()):
        consts[m.group(1)] = int(m.group(2))

levels = []   # (id, source file)
for f in sorted(glob.glob(os.path.join(LEVELS, '*.kt'))):
    src = open(f, encoding='utf-8').read()
    m = re.search(r'LevelDef\((-?\d+|LV_[A-Z0-9_]+),', src)
    if m:
        levels.append((int(m.group(1)) if not m.group(1).startswith('LV_') else consts[m.group(1)], os.path.basename(f), src))
levels.sort(key=lambda t: (t[0] < 0, t[0]))

def sid(i): return 'level_grave' if i < 0 else f'level_{i}'

expected = [('music', 'menu', 'title screen and menus')]
for i, name, src in levels:
    nice = re.sub(r'(?<=[a-z])(?=[A-Z])', ' ', re.sub(r'^(L\d+_|Unnumbered_)', '', name[:-3]))
    nice = nice if i < 0 else f'Level {i}: {nice}'
    expected.append(('music', sid(i), f'soundtrack, {nice}'))
    expected.append(('ambient', sid(i), f'ambient, {nice}' + (' (used for any area without its own file)' if i in AREAS else '')))
    for a in AREAS.get(i, []):
        if f'"{a}"' not in src:
            print(f'warning: AREAS lists "{a}" for level {i} but {name} does not mention it')
        expected.append(('ambient', f'{sid(i)}_{a}', f'ambient, {nice}, {a} area'))

have = {(kind, os.path.splitext(f)[0]): os.path.getsize(os.path.join(AUDIO, kind, f))
        for kind in ('music', 'ambient') if os.path.isdir(os.path.join(AUDIO, kind))
        for f in os.listdir(os.path.join(AUDIO, kind)) if f.endswith('.ogg')}

present = 0
for kind, name, what in expected:
    size = have.get((kind, name))
    present += size is not None
    mark = f'ok  {size / 1024:7.0f} KB' if size is not None else '--          '
    print(f'{mark}  audio/{kind}/{name}.ogg   {what}')
known = {(k, n) for k, n, _ in expected}
for (kind, name) in sorted(set(have) - known):
    print(f'warning: audio/{kind}/{name}.ogg is not a name the game asks for (typo?)')
for kind in ('music', 'ambient'):
    d = os.path.join(AUDIO, kind)
    if os.path.isdir(d):
        for f in sorted(os.listdir(d)):
            if not f.endswith('.ogg') and f != '.gitkeep':
                print(f'warning: audio/{kind}/{f} is not an .ogg file, the game ignores it')
total = sum(have.values())
print(f'\n{present} of {len(expected)} files present, {total / 1048576:.1f} MB')
