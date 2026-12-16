#!/usr/bin/env python3
"""List upstream Open Headunit commits that this fork has not reviewed yet, sorted for the Aiways U5.

The car: Adayo i.MX6 head unit, Android 4.4.2 (API 19), github flavor, Headunit Server (Auto/Manual)
over the phone's hotspot, no USB, no Native AA, no CarPlay, a wide 1920x720 screen.

Usage: upstream_check.py BASE UPSTREAM FORK [--max-chars N]
  BASE      last upstream commit already reviewed (or the merge base)
  UPSTREAM  upstream ref to compare (e.g. upstream/main)
  FORK      this fork's ref (e.g. origin/main), to flag files both sides changed
Prints Markdown to stdout. --max-chars 0 means no limit. The first line is "NEW=<count of likely+review>".
"""
import re
import subprocess
import sys

PKG = 'app/src/main/java/com/andrerinas/openheadunit/'

# Subjects that never matter for this car.
SKIP_SUBJECT = [
    r'carplay', r'\busb\b', r'libusb', r'dongle', r'\baoa\b', r'aawireless',
    r'\bfyt\b', r'duduauto', r'\bblink\b', r'topway', r'roadrover', r'dynavin', r'dongfeng', r'\bbaic\b',
    r'lynk', r'suding', r'carlinkit', r'hzbhd', r'unisoc', r'\bzj\b', r'\bzbt\b', r'xyauto', r'\bhct\b',
    r'mediatek', r'\bmt8163\b', r'\bola\b', r'qf k706', r'ac8257', r'allwinner', r'ti ducati', r'omap',
    r'translat', r'\blocales?\b', r'\bi18n\b', r'^strings', r'\bplay ?store\b', r'play console',
    r'hotspot', r'tethering', r'wi-?fi direct', r'\bp2p\b', r'native ?aa', r'nativeaa', r'rfcomm',
    r'bluetooth relay', r'esp32', r'shizuku', r'self[- ]?mode', r'loopback', r'\bvpn\b',
    r'^docs?\b', r'changelog', r'readme', r'^release', r'bump version', r'prepare \d', r'release beta',
    r'\btheme\b', r'dark ?mode', r'splash', r'accent', r'material 3',
    r'lock screen', r'locked unit', r'device admin', r'second screen.*(usb|rtp|pi receiver)',
    r'android 1[0-6]\+?', r'android 1[2-6]', r'api 3[0-6]', r'notification permission',
]
# Subjects that matter for this car even if the files would not say so.
LIKELY_SUBJECT = [
    r'android 4', r'kitkat', r'api 19', r'\b4\.[1-4]\b', r'4\.x', r'pre-?n\b', r'below android [5-7]',
    r'isdestroyed', r'below api 19',
    r'headunit server', r'head unit server', r'version request', r'version (exchange|negotiation)',
    r'adayo', r'i\.?mx6', r'freescale',
    r'late (map )?frames?', r'keyframe', r'ffmpeg', r'h\.?264', r'decoder', r'32-bit arm',
    r'ultrawide', r'widescreen', r'automatic dpi', r'density', r'\bdpi\b',
    r'navigation broadcast', r'navigation_update', r'turn ?(card|image|number|angle)', r'roundabout',
    r'low-end cpu', r'slow head units?', r'cpu work',
    r'\bgps\b', r'location', r'audio clock', r'audiotrack', r'\bpcm\b',
    r'reconnect', r'recover', r'staged wireless', r'dropped link', r'link loss',
]
# Code that this car does not run.
SKIP_PATH = [
    r'/res/values-', r'carplay', r'/connection/usb/', r'/connection/self/', r'/connection/wifi/direct/',
    r'/connection/wifi/modes/nativeaa/', r'/connection/wifi/modes/helper/', r'/connection/carkey/',
    r'fyt', r'^docs/', r'README', r'CHANGELOG', r'^tools/', r'/playstore/', r'/secondscreen/usb',
]
# Code that this car runs on every drive.
LIKELY_PATH = [
    PKG + r'aap/', PKG + r'decoder/', PKG + r'location/', PKG + r'connection/projection/',
    PKG + r'connection/wifi/modes/WifiLauncher(Auto|Manual)', PKG + r'connection/wifi/server/',
    PKG + r'connection/(CommManager|VideoStarvationPolicy|UnresponsivePeerPolicy|TeardownGuard)',
    PKG + r'extractor/', PKG + r'ssl/',
]
CODE = re.compile(r'^(app|contract)/src/(main|github)/')


def git(*args):
    return subprocess.run(['git', *args], capture_output=True, text=True, check=True).stdout


def any_match(patterns, text, flags=re.I):
    return any(re.search(p, text, flags) for p in patterns)


def classify(subject, files):
    s = subject.lower()
    code = [f for f in files if CODE.search(f)]
    if any_match(SKIP_SUBJECT, s):
        return 'skip'
    if files and all(any_match(SKIP_PATH, f) for f in files):
        return 'skip'
    if code and all(any_match(SKIP_PATH, f) for f in code):
        return 'skip'
    if any_match(LIKELY_SUBJECT, s):
        return 'likely'
    if code and sum(any_match(LIKELY_PATH, f, 0) for f in code) * 2 >= len(code):
        return 'likely'
    if not code:
        return 'skip'  # tests, tools or docs only
    return 'review'


def main():
    args = sys.argv[1:]
    max_chars = 60000
    if '--max-chars' in args:
        i = args.index('--max-chars')
        max_chars = int(args[i + 1])
        del args[i:i + 2]
    if len(args) != 3:
        sys.exit(__doc__)
    base, upstream, fork = args
    fork_files = set(git('diff', '--name-only', git('merge-base', fork, upstream).strip(), fork).split())
    rows = {'likely': [], 'review': [], 'skip': []}
    log = git('log', '--no-merges', '--reverse', '--format=%H%x09%ad%x09%s', '--date=short', f'{base}..{upstream}')
    for line in log.splitlines():
        sha, date, subject = line.split('\t', 2)
        files = [f for f in git('show', '--name-only', '--format=', sha).split() if f]
        overlap = len(set(files) & fork_files)
        rows[classify(subject, files)].append((sha, date, subject, overlap))

    tags = git('tag', '--merged', upstream, '--no-merged', base, '--sort=-creatordate').split()
    if any(t.startswith('upstream/') for t in tags):  # the workflow fetches upstream's tags under upstream/
        tags = [t[len('upstream/'):] for t in tags if t.startswith('upstream/')]
    head = git('rev-parse', upstream).strip()
    out = [f"NEW={len(rows['likely']) + len(rows['review'])}",
           f"Upstream `{head[:9]}` compared with the last reviewed commit `{base[:9]}`.", '']
    if tags:
        out.append('**New upstream releases:** ' + ', '.join(tags[:10]))
        out.append('')
    out.append(f"**Likely worth porting:** {len(rows['likely'])}  ·  **To look at:** {len(rows['review'])}"
               f"  ·  **Skipped (not this car):** {len(rows['skip'])}")
    out.append('')
    out.append('⚠ marks a commit that touches a file this fork changed too, so expect a conflict when cherry-picking.')
    out.append('')

    def section(title, items, checkbox):
        lines = [f'### {title} ({len(items)})', '']
        for sha, date, subject, overlap in items:
            mark = ' ⚠' if overlap else ''
            box = '- [ ] ' if checkbox else '- '
            subject = subject.replace('@', '@​')  # never mention anyone from an issue
            lines.append(f'{box}{date} [`{sha[:9]}`](https://github.com/andreknieriem/open-headunit/commit/{sha}) {subject}{mark}')
        lines.append('')
        return lines

    out += section('Likely worth porting', rows['likely'], True)
    out += ['<details><summary>To look at</summary>', ''] + section('To look at', rows['review'], True) + ['</details>', '']
    tail = [f'After reviewing, set `.github/upstream-watch/reviewed` to `{head}` so the next run lists only newer commits.']
    skipped = ['<details><summary>Skipped (CarPlay, USB, other head units, Native AA, translations, docs)</summary>', '']
    skipped += [f'- {sha[:9]} {subject}' for sha, _, subject, _ in rows['skip']] + ['', '</details>', '']
    text = '\n'.join(out + skipped + tail)
    if max_chars and len(text) > max_chars:
        text = '\n'.join(out + [f"_{len(rows['skip'])} skipped commits are left out here to fit; the full list is in the workflow run summary._", ''] + tail)
    if max_chars and len(text) > max_chars:
        cut = text[:max_chars - 300]
        text = cut[:cut.rfind('\n')] + '\n\n_The list is longer than an issue can hold; the full list is in the workflow run summary._\n\n' + tail[0]
    print(text)

if __name__ == '__main__':
    main()
