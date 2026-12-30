"""Compare UTF-8 prefixes of the handbook. Run from the repository root with Python -B.

Pass earlier git revisions as arguments, oldest first. No provider or tokenizer is involved.
"""
from pathlib import Path
from os.path import commonprefix
import subprocess
import sys

from gen_full import stable_order

FILE = 'docs/LUANCHER-FULL.md'


def compare(previous, current):
    return len(commonprefix([previous.encode('utf-8'), current.encode('utf-8')]))


def report(revisions):
    versions = [(rev, subprocess.check_output(['git', 'show', rev + ':' + FILE]).decode('utf-8'))
                for rev in revisions]
    versions.append(('workspace', Path(FILE).read_text(encoding='utf-8')))
    print('UTF-8 bytes of common prefix. Raw revisions vs the same pair with stable chapter order.')
    for (left, older), (right, newer) in zip(versions, versions[1:]):
        print(f'{left} -> {right}: {compare(older, newer)} raw, '
              f'{compare(stable_order(older), stable_order(newer))} reordered')
    text = versions[-1][1]
    if stable_order(text) != text:
        raise ValueError('Regenerate the handbook first')
    # Place the first possible edit right after the service heading.
    changed = text.replace('## Services\n', '## Services\nNew entry\n', 1)
    print(f'Edit at first service: {compare(text, changed)} of {len(text.encode())} bytes unchanged')
    print('These are document bytes, not a measured cache hit or an invoice estimate.')


if __name__ == '__main__':
    report(sys.argv[1:] or ['HEAD'])
