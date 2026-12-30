"""Run the generator and its public API checks on isolated inputs inside the ignored build directory."""
from pathlib import Path
import shutil
import subprocess
import sys

root = Path(__file__).resolve().parents[3]
temp = root / "lua-mod/build/tmp/lua-offline/doccheck"
for name in ("launcher-app/resources/docs", "vscode-luancher/data"):
    (temp / name).mkdir(exist_ok=True, parents=True)

for pattern in (
    "tools/*.py", "tools/*.txt", "tools/check_public.js", "tools/check_results.js", "tools/check_examples.js", "tools/check_libraries.js",
    "launcher-app/ui/vendor/luaparse/luaparse.js", "vscode-luancher/templates.js",
    "vscode-luancher/snippets/luancher.json", "README.md", "vscode-luancher/README.md",
    "docs/guide.md", "docs/blocks.md", "launcher-app/resources/imports/*",
    "launcher-app/resources/scripts/*.lua", "lua-mod/src/main/resources/assets/luancher/lua/*.lua",
):
    for path in root.glob(pattern):
        if path.is_file():
            target = temp / path.relative_to(root)
            target.parent.mkdir(exist_ok=True, parents=True)
            shutil.copyfile(path, target)

subprocess.run([sys.executable, "-B", "-X", "utf8", "tools/gen_api.py", "--docs-only"], cwd=temp, check=True)
# check_examples calls check_public.regression(), declarations() and publicErrors() on this fresh output.
subprocess.run(["node", "tools/check_examples.js"], cwd=temp, check=True)
