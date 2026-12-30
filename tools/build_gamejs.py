"""Copies the launcher's JavaScript translators into the mod and the VS Code extension.

The game runs them with Rhino, which does not know classes, arrow functions and the other newer JavaScript, so they
are compiled down to ES5 with TypeScript (launcher-app/node_modules, `npm install` first). The VS Code extension runs
them in Node as they are.
"""
import os
import shutil
import subprocess
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
UI = os.path.join(ROOT, 'launcher-app', 'ui')
GAME_JS = os.path.join(ROOT, 'lua-mod', 'src', 'main', 'resources', 'assets', 'luancher', 'js')
VSCODE_JS = os.path.join(ROOT, 'vscode-luancher', 'translate')

# load order (each file adds to the global CodeTranslate object)
FILES = [
    'vendor/luaparse/luaparse.js',
    'translate/apiblocks.js',
    'translate/blockdefs.js',
    'translate/blockgen.js',        # sets up a stand-in for Blockly that lua_compressed.js loads into
    'vendor/blockly/lua_compressed.js',
    'translate/lua2py.js',
    'translate/py2lua.js',
    'translate/lua2blocks.js',
]


def main():
    tsc = os.path.join(ROOT, 'launcher-app', 'node_modules', 'typescript', 'lib', 'tsc.js')
    if not os.path.exists(tsc):
        sys.exit('TypeScript is missing: run "npm install" in launcher-app first')
    tmp = os.path.join(ROOT, 'lua-mod', 'build', 'gamejs')
    if os.path.isdir(tmp):
        shutil.rmtree(tmp)
    to_compile = [f for f in FILES if f != 'vendor/luaparse/luaparse.js']
    # py2lua.js needs more stack than Node's default for type inference.
    subprocess.run(['node', '--stack-size=3900', tsc, '--allowJs', '--noCheck', '--skipLibCheck', '--target', 'ES5', '--downlevelIteration', '--lib', 'es2020,dom',
                    '--removeComments', '--outDir', tmp] + [os.path.join(UI, f) for f in to_compile], check=True, cwd=UI, shell=False)
    os.makedirs(GAME_JS, exist_ok=True)
    for f in os.listdir(GAME_JS):
        if f.endswith('.js') or f == 'load.txt':
            os.remove(os.path.join(GAME_JS, f))
    order = []
    for f in FILES:
        base = os.path.basename(f)
        src = os.path.join(UI, f) if f == 'vendor/luaparse/luaparse.js' else os.path.join(tmp, f)
        shutil.copyfile(src, os.path.join(GAME_JS, base))
        order.append(base)
    with open(os.path.join(GAME_JS, 'load.txt'), 'w', encoding='utf-8', newline='\n') as fh:
        fh.write('\n'.join(order) + '\n')
    shutil.copyfile(os.path.join(UI, 'vendor', 'blockly', 'LICENSE.txt'), os.path.join(GAME_JS, 'BLOCKLY-LICENSE.txt'))
    shutil.copyfile(os.path.join(UI, 'vendor', 'luaparse', 'LICENSE.txt'), os.path.join(GAME_JS, 'LUAPARSE-LICENSE.txt'))
    if os.path.isdir(os.path.dirname(VSCODE_JS)):
        os.makedirs(VSCODE_JS, exist_ok=True)
        for f in ('vendor/luaparse/luaparse.js', 'translate/lua2py.js', 'translate/py2lua.js'):
            shutil.copyfile(os.path.join(UI, f), os.path.join(VSCODE_JS, os.path.basename(f)))
    print('game js:', len(order), 'files ->', os.path.relpath(GAME_JS, ROOT))


if __name__ == '__main__':
    main()
