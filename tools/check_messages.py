"""Verify the actual error strings shown in Docs, even when valid names remain in comments."""
import re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
ROW = re.compile(r'^\| `([^`]+)` \| ([^|\n]+) \| ([^|\n]+) \|$', re.M)
QUOTED = r'"(?:\\.|[^"\\\n])*"|\'(?:\\.|[^\'\\\n])*\''
LEXERS = {
    '.lua': re.compile(r'--\[(=*)\[.*?\]\1\]|--[^\n]*|' + QUOTED, re.S),
    '.java': re.compile(r'//[^\n]*|/\*.*?\*/|' + QUOTED, re.S),
}


def literals(text, suffix):
    """Match whole literal parts. Only trim punctuation around interpolated values."""
    code = []
    end = 0
    for match in LEXERS[suffix].finditer(text):
        token = match[0]
        code.append(text[end:match.start()])
        end = match.end()
        if token.startswith(('--', '//', '/*')):
            continue
        code.append(token)
        value = token[1:-1].replace(r'\"', '"')
        yield value
        # The UI pastes the assembled message, with e.g. a variable file name or time limit.
        fragment = value.removeprefix(' ms). ').removeprefix(': ').removeprefix("' ")
        for ending in (' (more than ', ' (limit ', ' "', " '"):
            fragment = fragment.removesuffix(ending)
        if fragment.strip() != value:
            yield fragment.strip()
    code.append(text[end:])
    if suffix == '.lua':
        body = ''.join(code)
        # xyz reports the caller's name followed by a shared argument error.
        suffixes = re.findall(r'rawerror\(\(what or "position"\) \.\. "(: [^"\n]+)"', body)
        for caller in re.findall(r'\bxyz\(a, b, c, "(\w+)"\)', body):
            for diagnostic in suffixes:
                yield caller + diagnostic


def mismatches(guide, sources):
    page = guide.split('### Common errors\n', 1)[-1].split('\n## ', 1)[0]
    rows = ROW.findall(page)
    lines = [line for line in page.splitlines() if line.lstrip().startswith('|')
             and not line.startswith(('| Engine message or fragment |', '|---'))]
    if not rows or len(rows) != len(lines):
        raise ValueError('Missing or malformed Common errors table')
    actual = set()
    for path, text in sources:
        actual.update(literals(text, path.suffix))
    seen, errors = set(), []
    for message, cause, fix in rows:
        if message not in actual:
            errors.append('Missing or changed diagnostic: ' + message)
        if message in seen or len(cause) < 10 or len(fix) < 10:
            errors.append('Duplicate or incomplete entry: ' + message)
        seen.add(message)
    return errors


def verify():
    sources = (ROOT / 'lua-mod/src/main/resources/assets/luancher/lua',
               ROOT / 'lua-mod/src/main/java/dev/luancher/mod',
               ROOT / 'launcher-app/resources/imports')
    files = (path for folder in sources for path in folder.rglob('*') if path.suffix in LEXERS)
    guide = (ROOT / 'docs/guide.md').read_text(encoding='utf-8')
    errors = mismatches(guide, ((p, p.read_text(encoding='utf-8')) for p in files))
    if errors:
        raise ValueError('\n'.join(errors))
    return len(ROW.findall(guide.split('### Common errors\n', 1)[1].split('\n## ', 1)[0]))


if __name__ == '__main__':
    print(verify(), 'diagnostics verified against Java, Lua and libraries')
