# Packs vscode-luancher/ into extensions/luancher-lua-<version>.vsix (a zip with a VSIX manifest) without vsce/npm.
# The block editor and the translators come straight from the launcher (launcher-app/ui), so both stay the same.
import json, os, zipfile

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.join(HERE, '..', 'vscode-luancher')
UI = os.path.join(HERE, '..', 'launcher-app', 'ui')
pkg = json.load(open(os.path.join(ROOT, 'package.json'), encoding='utf-8'))
os.makedirs(os.path.join(HERE, '..', 'extensions'), exist_ok=True)
out = os.path.join(HERE, '..', 'extensions', f"luancher-lua-{pkg['version']}.vsix")

# zip path -> file on disk, from the launcher
EXTRA = {}
def add_tree(src, dest):
    for base, _, files in os.walk(src):
        for f in files:
            full = os.path.join(base, f)
            EXTRA[dest + '/' + os.path.relpath(full, src).replace(os.sep, '/')] = full
add_tree(os.path.join(UI, 'vendor', 'blockly'), 'blocks/blockly')
EXTRA['blocks/luaparse.js'] = os.path.join(UI, 'vendor', 'luaparse', 'luaparse.js')
EXTRA['blocks/scratch.js'] = os.path.join(UI, 'scratch.js')
EXTRA['blocks/editor.js'] = os.path.join(ROOT, 'webview', 'editor.js')
for f in ('apiblocks.js', 'blockdefs.js', 'blockgen.js', 'lua2blocks.js'):
    EXTRA['blocks/translate/' + f] = os.path.join(UI, 'translate', f)
for f in ('lua2py.js', 'py2lua.js'):
    EXTRA['translate/' + f] = os.path.join(UI, 'translate', f)
EXTRA['translate/luaparse.js'] = os.path.join(UI, 'vendor', 'luaparse', 'luaparse.js')

manifest = f'''<?xml version="1.0" encoding="utf-8"?>
<PackageManifest Version="2.0.0" xmlns="http://schemas.microsoft.com/developer/vsx-schema/2011">
  <Metadata>
    <Identity Language="en-US" Id="{pkg['name']}" Version="{pkg['version']}" Publisher="{pkg['publisher']}"/>
    <DisplayName>{pkg['displayName']}</DisplayName>
    <Description xml:space="preserve">{pkg['description']}</Description>
    <Categories>{','.join(pkg['categories'])}</Categories>
    <Properties>
      <Property Id="Microsoft.VisualStudio.Code.Engine" Value="{pkg['engines']['vscode']}"/>
      <Property Id="Microsoft.VisualStudio.Code.ExtensionKind" Value="workspace"/>
    </Properties>
    <Icon>extension/icon.png</Icon>
  </Metadata>
  <Installation><InstallationTarget Id="Microsoft.VisualStudio.Code"/></Installation>
  <Dependencies/>
  <Assets>
    <Asset Type="Microsoft.VisualStudio.Code.Manifest" Path="extension/package.json" Addressable="true"/>
    <Asset Type="Microsoft.VisualStudio.Services.Content.Details" Path="extension/README.md" Addressable="true"/>
    <Asset Type="Microsoft.VisualStudio.Services.Icons.Default" Path="extension/icon.png" Addressable="true"/>
  </Assets>
</PackageManifest>
'''
types = '''<?xml version="1.0" encoding="utf-8"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
  <Default Extension=".json" ContentType="application/json"/>
  <Default Extension=".js" ContentType="application/javascript"/>
  <Default Extension=".md" ContentType="text/markdown"/>
  <Default Extension=".txt" ContentType="text/plain"/>
  <Default Extension=".png" ContentType="image/png"/>
  <Default Extension=".vsixmanifest" ContentType="text/xml"/>
  <Default Extension=".svg" ContentType="image/svg+xml"/>
  <Default Extension=".gif" ContentType="image/gif"/>
  <Default Extension=".mp3" ContentType="audio/mpeg"/>
  <Default Extension=".wav" ContentType="audio/wav"/>
  <Default Extension=".ogg" ContentType="audio/ogg"/>
  <Default Extension=".cur" ContentType="application/octet-stream"/>
  <Default Extension=".css" ContentType="text/css"/>
</Types>
'''
with zipfile.ZipFile(out, 'w', zipfile.ZIP_DEFLATED) as z:
    z.writestr('extension.vsixmanifest', manifest)
    z.writestr('[Content_Types].xml', types)
    written = set()
    for name, full in EXTRA.items():
        z.write(full, 'extension/' + name)
        written.add(name)
    for base, _, files in os.walk(ROOT):
        for f in files:
            full = os.path.join(base, f)
            name = os.path.relpath(full, ROOT).replace(os.sep, '/')
            if name in written or name.startswith('webview/'):
                continue
            z.write(full, 'extension/' + name)
print(os.path.abspath(out))
