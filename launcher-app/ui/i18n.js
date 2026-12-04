'use strict';
// Launcher languages. The UI is written in English; for another language every text on screen (and every new one,
// through a MutationObserver) is looked up here and replaced. Code, logs, file names, mod pages and the docs stay as
// they are. The other languages are in ui/lang/<code>.js: each one is a list of translations in the order of KEYS
// below (and of the patterns), added with I18N.add(code, name, texts, patterns).
(function () {
  const LANGS = { en: 'English', pl: 'Polski' };
  const LANG_ORDER = ['en', 'pl', 'de', 'es', 'fr', 'it', 'pt', 'cs', 'ru', 'uk', 'zh'];

  const pl = {
    // title bar, tabs, overview
    'Minimize': 'Minimalizuj', 'Maximize': 'Maksymalizuj', 'Close': 'Zamknij',
    'Instances': 'Instancje', 'New instance': 'Nowa instancja', 'Accounts': 'Konta',
    'Overview': 'Przegląd', 'Scripts': 'Skrypty', 'Mods': 'Mody', 'Addons': 'Dodatki', 'Console': 'Konsola',
    'Docs': 'Dokumentacja', 'Settings': 'Ustawienia', 'PLAY': 'GRAJ', 'Preparing…': 'Przygotowuję…',
    'Game connected': 'Gra połączona', 'Lua scripts are off for this version.': 'Skrypty Lua są wyłączone w tej wersji.',
    'The Lua mod is built for Minecraft': 'Mod Lua jest zbudowany dla Minecrafta',
    'with Fabric. This instance plays normally, with Modrinth mods, but without scripts. Create a':
      'z Fabric. Ta instancja działa normalnie, z modami z Modrinth, ale bez skryptów. Utwórz instancję',
    'instance to use Lua.': ', żeby używać Lua.',
    '.lua files in this instance': 'plików .lua w tej instancji', 'jars in the mods folder': 'plików jar w folderze mods',
    'given to the game': 'dla gry', 'Memory': 'Pamięć', 'Memory:': 'Pamięć:', 'Game version': 'Wersja gry',
    'Fabric': 'Fabric', 'Folders': 'Foldery', 'Game folder': 'Folder gry', 'Worlds': 'Światy', 'Logs': 'Logi',
    'Screenshots': 'Zrzuty ekranu', 'Keys in game': 'Klawisze w grze', 'Script panel and code editor': 'Panel skryptów i edytor kodu',
    'Lua console: logs, errors and a prompt': 'Konsola Lua: logi, błędy i wiersz poleceń',
    'Reset: ends all running code and undoes its game changes': 'Reset: kończy cały działający kod i cofa jego zmiany w grze',
    'Minecraft with Lua 5.1.5 scripts, mods and addons': 'Minecraft ze skryptami Lua 5.1.5, modami i dodatkami',
    'Minecraft with Lua 5.1.5 scripts, Modrinth mods and addons': 'Minecraft ze skryptami Lua 5.1.5, modami z Modrinth i dodatkami',
    'Minecraft 1.21 to 26.3': 'Minecraft od 1.21 do 26.3',
    'Pick the account for PLAY, or press ▶ next to another account to start one more game at the same time.':
      'Wybierz konto do GRAJ albo kliknij ▶ przy innym koncie, żeby uruchomić jeszcze jedną grę naraz.',
    'Start another game with another account': 'Uruchom kolejną grę na innym koncie',
    'Accounts: add, switch, remove, play with more accounts': 'Konta: dodawaj, przełączaj, usuwaj, graj na kilku naraz',
    'Microsoft account': 'Konto Microsoft', 'Offline account': 'Konto offline', 'Offline name': 'Nazwa offline',
    'Offline': 'Offline', 'Use': 'Użyj', 'Use this account for PLAY': 'Użyj tego konta do GRAJ',
    'Already playing': 'Już gra', 'Start a game with this account now (more games can run at once)': 'Uruchom grę na tym koncie (może działać kilka gier naraz)',
    'Remove this account from Luancher': 'Usuń to konto z Luanchera', 'Remove account': 'Usuń konto',
    'No accounts yet. Add a Microsoft account or an offline name.': 'Nie ma jeszcze kont. Dodaj konto Microsoft albo nazwę offline.',
    'Sign in in the Microsoft window': 'Zaloguj się w oknie Microsoft', 'Signed in as ': 'Zalogowano jako ',
    'Any name for singleplayer and offline servers. 3-16 characters: letters, digits or _.': 'Dowolna nazwa do gry jednoosobowej i serwerów offline. 3-16 znaków: litery, cyfry lub _.',
    'The name must have 3-16 characters: letters, digits or _': 'Nazwa musi mieć 3-16 znaków: litery, cyfry lub _',
    'Set your name': 'Ustaw nazwę', 'Add': 'Dodaj', 'Add an account first': 'Najpierw dodaj konto', 'Unknown account': 'Nieznane konto',
    'No name': 'Bez nazwy',
    // scripts
    'Choose a script': 'Wybierz skrypt', 'Choose or create a script on the left.': 'Wybierz albo utwórz skrypt po lewej.',
    'New script': 'Nowy skrypt', 'New block script (ScratchCode)': 'Nowy skrypt z bloków (ScratchCode)', 'New block script': 'Nowy skrypt z bloków',
    'Run': 'Uruchom', 'Save': 'Zapisz', 'Reset': 'Reset', 'Saved': 'Zapisano', 'Show file': 'Pokaż plik',
    'Move to Recycle Bin': 'Przenieś do kosza', 'Moved to the Recycle Bin': 'Przeniesiono do kosza', 'Move': 'Przenieś',
    'Save and run in game (F5). Every click is a new run': 'Zapisz i uruchom w grze (F5). Każde kliknięcie to nowe uruchomienie',
    'Reset: end all running code and undo what it changed in the game (End in game)': 'Reset: zakończ cały działający kod i cofnij jego zmiany w grze (End w grze)',
    'Reset: code ended, game changes undone': 'Reset: kod zakończony, zmiany w grze cofnięte',
    'Which game gets Run and Reset': 'Która gra dostaje Uruchom i Reset', 'All games': 'Wszystkie gry',
    'The language of this script. Picking another one translates the code to it': 'Język tego skryptu. Wybranie innego tłumaczy na niego kod',
    'mLua: Lua': 'mLua: Lua', 'mPy: Python (PyCode)': 'mPy: Python (PyCode)', 'mBlock: ScratchCode blocks': 'mBlock: bloki ScratchCode',
    'Show the Lua these blocks make': 'Pokaż kod Lua, który tworzą te bloki', 'Click or drag to scroll': 'Kliknij albo przeciągnij, żeby przewinąć',
    'Unsaved changes': 'Niezapisane zmiany', 'Discard': 'Odrzuć', 'Running': 'Działa', 'No Lua scripts': 'Brak skryptów Lua',
    'No scripts yet': 'Nie ma jeszcze skryptów', 'Start the game to run scripts from here': 'Uruchom grę, żeby uruchamiać stąd skrypty',
    'Saved. In game: Right Shift, then Run': 'Zapisano. W grze: prawy Shift, potem Uruchom',
    'Start the game first, then Run sends the script to it': 'Najpierw uruchom grę, wtedy Uruchom wyśle do niej skrypt',
    'Could not run the script': 'Nie udało się uruchomić skryptu', 'Click to go to the line': 'Kliknij, żeby przejść do linii',
    'File name: .lua for Lua, .py for Python (PyCode). Use a folder with a slash, e.g. pvp/aura.lua':
      'Nazwa pliku: .lua dla Lua, .py dla Pythona (PyCode). Folder podaj przez ukośnik, np. pvp/aura.lua',
    'Lua file name. Use a folder with a slash, e.g. pvp/aura.lua': 'Nazwa pliku Lua. Folder podaj przez ukośnik, np. pvp/aura.lua',
    'Name of the block script (ScratchCode). It is saved as name.mblock': 'Nazwa skryptu z bloków (ScratchCode). Zapisuje się jako nazwa.mblock',
    'Create': 'Utwórz', 'This file name is not allowed': 'Ta nazwa pliku jest niedozwolona', 'Turn on': 'Włącz', 'Turn off': 'Wyłącz',
    'Replace file': 'Zastąp plik', 'Replace': 'Zastąp', 'Change': 'Zmień', 'Undo': 'Cofnij',
    // mods
    'Browse Modrinth': 'Przeglądaj Modrinth', 'Installed': 'Zainstalowane', 'Load more': 'Wczytaj więcej',
    'Search mods for this version…': 'Szukaj modów do tej wersji…', 'Relevance': 'Trafność', 'Downloads': 'Pobrania',
    'Follows': 'Obserwujący', 'Updated': 'Aktualizacja', 'Enabled': 'Włączony', 'Disabled': 'Wyłączony', 'Remove mod': 'Usuń mod',
    'Remove': 'Usuń', 'Install': 'Zainstaluj', 'Update': 'Aktualizuj', 'Searching Modrinth…': 'Szukam w Modrinth…',
    'Could not reach Modrinth: ': 'Brak połączenia z Modrinth: ', 'Not downloaded yet': 'Jeszcze nie pobrane',
    'No mods yet. Fabric API and the Lua mod are added when you press Play.': 'Nie ma jeszcze modów. Fabric API i mod Lua dodają się po kliknięciu GRAJ.',
    'This is a Vanilla instance. Mods need a Fabric instance.': 'To instancja Vanilla. Mody wymagają instancji Fabric.',
    'Mods need a Fabric instance': 'Mody wymagają instancji Fabric', 'Close the game first, mods load only at start': 'Najpierw zamknij grę, mody wczytują się tylko przy starcie',
    // addons and libraries
    'Addons change how you write scripts. Turn one on for this instance; it stays on until you turn it off.':
      'Dodatki zmieniają sposób pisania skryptów. Włącz dodatek w tej instancji; zostaje włączony, aż go wyłączysz.',
    'Libraries': 'Biblioteki',
    'Libraries are ready-made Lua modules that turn long code into one line. Installing copies one to':
      'Biblioteki to gotowe moduły Lua, które zamieniają długi kod w jedną linijkę. Instalacja kopiuje moduł do',
    '; load it in a script with': '; wczytasz go w skrypcie przez',
    'On': 'Wł.', 'Off': 'Wył.', 'Not installed': 'Niezainstalowana', 'Installed (update available)': 'Zainstalowana (jest aktualizacja)',
    'Copy example': 'Kopiuj przykład', 'Example copied': 'Skopiowano przykład',
    'Build scripts from blocks, like Scratch': 'Buduj skrypty z bloków, jak w Scratchu',
    'Write scripts in Python instead of Lua': 'Pisz skrypty w Pythonie zamiast w Lua',
    // console
    'Info': 'Info', 'Warnings': 'Ostrzeżenia', 'Errors': 'Błędy', 'Lua only': 'Tylko Lua', 'Search logs…': 'Szukaj w logach…',
    'Copy': 'Kopiuj', 'Clear': 'Wyczyść', 'Logs copied': 'Skopiowano logi', 'Start the game first': 'Najpierw uruchom grę',
    'Game logs appear here after you click Play.': 'Logi gry pojawią się tu po kliknięciu GRAJ.',
    'Run Lua in the game, e.g. print(Services.PlayerService.GetPosition())': 'Uruchom Lua w grze, np. print(Services.PlayerService.GetPosition())',
    'Run Lua in the game, e.g. print(Services.PlayerService.GetPosition())   (Up / Down = history)': 'Uruchom Lua w grze, np. print(Services.PlayerService.GetPosition())   (Góra / Dół = historia)',
    'Start the game to run Lua here': 'Uruchom grę, żeby wykonywać tu Lua',
    'Game started': 'Gra uruchomiona', 'Game started. In game: Right Shift = scripts, F9 = Lua console': 'Gra uruchomiona. W grze: prawy Shift = skrypty, F9 = konsola Lua',
    'The game closed with an error. Details are in the Console tab.': 'Gra zamknęła się z błędem. Szczegóły są w zakładce Konsola.',
    'Close this game': 'Zamknij tę grę',
    // docs
    'Guide': 'Poradnik', 'Reference': 'Dokumentacja API', 'Copy for AI': 'Kopiuj dla AI', 'Search functions…': 'Szukaj funkcji…',
    'Search the guide…': 'Szukaj w poradniku…', 'Every function with an example. Run an example in the game or copy it into a script.':
      'Każda funkcja z przykładem. Uruchom przykład w grze albo skopiuj go do skryptu.',
    'The whole reference is written so you can paste it into an AI and ask it to write scripts.': 'Cała dokumentacja jest napisana tak, żeby można ją było wkleić do AI i poprosić o skrypty.',
    'Run this example in the game (the output goes to the Console tab)': 'Uruchom ten przykład w grze (wynik trafia do zakładki Konsola)',
    'Edit': 'Edytuj', 'Change the example before you run it': 'Zmień przykład przed uruchomieniem', 'Copy the example': 'Skopiuj przykład',
    'Start the game first, then the examples run in it': 'Najpierw uruchom grę, wtedy przykłady uruchomią się w niej',
    'Sent to the game. The output is in the Console tab.': 'Wysłano do gry. Wynik jest w zakładce Konsola.',
    'Done': 'Gotowe', 'Nothing found': 'Nic nie znaleziono', 'Objects': 'Obiekty',
    'Nothing found. Try another word, for example "break", "attack" or "hook".': 'Nic nie znaleziono. Spróbuj innego słowa, np. „break”, „attack” albo „hook”.',
    'Fixed lists of values. Type Enum.Name. in the editor to see every value.': 'Stałe listy wartości. Wpisz Enum.Nazwa. w edytorze, żeby zobaczyć wszystkie.',
    'The whole API reference is in the clipboard. Paste it into your AI chat.': 'Cała dokumentacja API jest w schowku. Wklej ją do czatu z AI.',
    // settings
    'Instance name': 'Nazwa instancji', 'Window width': 'Szerokość okna', 'Window height': 'Wysokość okna',
    'Extra JVM arguments': 'Dodatkowe argumenty JVM', 'e.g. -XX:+UseZGC': 'np. -XX:+UseZGC',
    'Custom Java (empty = Java from Mojang, recommended)': 'Własna Java (puste = Java od Mojang, zalecane)',
    'Hide the launcher while the game runs': 'Ukryj launcher, gdy gra działa', 'Remove from list': 'Usuń z listy',
    'Save settings': 'Zapisz ustawienia', 'Settings saved': 'Zapisano ustawienia', 'Remove instance': 'Usuń instancję',
    'Launcher': 'Launcher', 'Theme': 'Motyw', 'Language': 'Język', 'Custom colour': 'Własny kolor',
    'The theme and the language are for the whole launcher. The theme colour also goes to the game (Luancher menus).':
      'Motyw i język dotyczą całego launchera. Kolor motywu trafia też do gry (menu Luanchera).',
    'This instance': 'Ta instancja',
    // modals and new instance
    'Cancel': 'Anuluj', 'OK': 'OK', 'Name': 'Nazwa', 'My instance': 'Moja instancja', 'Minecraft version': 'Wersja Minecrafta',
    'Mod loader': 'Loader modów', 'Fabric (mods and Lua)': 'Fabric (mody i Lua)', 'Vanilla (no mods)': 'Vanilla (bez modów)',
    'Give it a name': 'Nadaj nazwę', 'Lua scripts, addons and the mod menu work on this version.': 'Skrypty Lua, dodatki i menu modów działają w tej wersji.',
    'Could not load the version list, offline?': 'Nie udało się wczytać listy wersji. Brak internetu?',
    'Vanilla': 'Vanilla', 'Enums': 'Enumy', 'Services': 'Serwisy',
    'Files': 'Pliki', 'INSTALLING…': 'INSTALUJĘ…', 'CLOSE GAME': 'ZAMKNIJ GRĘ', 'PLAYING ELSEWHERE': 'GRA GDZIE INDZIEJ',
    'INSTALL & PLAY': 'ZAINSTALUJ I GRAJ', 'used by PLAY': 'używane przez GRAJ', 'Fabric latest': 'Fabric najnowszy',
    'A separate game folder with its own mods, scripts and worlds.': 'Osobny folder gry z własnymi modami, skryptami i światami.',
    // errors from the main process
    'At least one instance has to stay': 'Musi zostać co najmniej jedna instancja', 'Close the game first': 'Najpierw zamknij grę',
    'No such instance': 'Nie ma takiej instancji', 'Unknown Minecraft version': 'Nieznana wersja Minecrafta',
    'An installation is in progress': 'Trwa instalacja', 'Folder not allowed': 'Ten folder jest niedozwolony',
    // appearance (look)
    "Appearance": "Wygląd",
    "Reset look": "Przywróć wygląd",
    "Theme colour": "Kolor motywu",
    "Second colour": "Drugi kolor",
    "Background": "Tło",
    "Pattern": "Wzór",
    "Pattern strength": "Siła wzoru",
    "Pattern size": "Rozmiar wzoru",
    "Corner roundness": "Zaokrąglenie rogów",
    "Launcher size": "Rozmiar launchera",
    "Glow": "Poświata",
    "Animations": "Animacje",
    "Pattern on cards": "Wzór na kartach",
    "The look is for the whole launcher. The theme colour also goes to the game (Luancher menus), at once if the game runs.": "Wygląd dotyczy całego launchera. Kolor motywu trafia też do gry (menu Luanchera), od razu, jeśli gra działa.",
    "Midnight": "Północ",
    "Graphite": "Grafit",
    "Navy": "Granat",
    "Forest": "Las",
    "Wine": "Wino",
    "Black": "Czerń",
    "Tinted": "Zabarwione",
    "Grid": "Siatka",
    "Blueprint": "Plan",
    "Dots": "Kropki",
    "Lines": "Linie",
    "None": "Brak",
    // launcher updates
    "Updates": "Aktualizacje",
    "Check for updates": "Sprawdź aktualizacje",
    "Up to date": "Aktualny",
    "New version:": "Nowa wersja:",
    "A new Luancher version is out": "Jest nowa wersja Luanchera",
    "Downloading the update...": "Pobieram aktualizację...",
    // debugger
    "Paused at line": "Zatrzymano w linii",
    "Continue": "Dalej",
    "Step": "Krok",
    "Stop": "Zatrzymaj",
    "Variables": "Zmienne",
    "Call stack": "Stos wywołań",
    "No local variables here": "Brak zmiennych lokalnych",
    "Run on to the next breakpoint (F8)": "Uruchom dalej do następnego punktu przerwania (F8)",
    "Run one line and stop again (F10)": "Wykonaj jedną linię i zatrzymaj (F10)",
    "End this script": "Zakończ ten skrypt",
    "Breakpoints in this script. Click a line number to add or remove one": "Punkty przerwania w tym skrypcie. Kliknij numer linii, aby dodać lub usunąć",
    "A script is paused at a breakpoint": "Skrypt zatrzymał się na punkcie przerwania",
    "Show": "Pokaż",
    "name.lua, .py, .mblock...": "nazwa.lua, .py, .mblock...",
    "Python scripts need the PyCode addon (Addons tab)": "Skrypty Python wymagają dodatku PyCode (zakładka Dodatki)",
    "Block scripts need the ScratchCode addon (Addons tab)": "Skrypty z bloków wymagają dodatku ScratchCode (zakładka Dodatki)",
  };

  // Texts with values inside: [pattern, replacement].
  const plPatterns = [
    [/^Discard the changes in (.+)\?$/, 'Odrzucić zmiany w $1?'],
    [/^Lua scripts need Minecraft (.+)\. Mods from Modrinth still work here\.$/, 'Skrypty Lua wymagają Minecrafta $1. Mody z Modrinth nadal tu działają.'],
    [/^Lua needs a Minecraft (.+) instance$/, 'Lua wymaga instancji Minecraft $1'],
    [/^Lua needs Minecraft (.+)$/, 'Lua wymaga Minecrafta $1'],
    [/^Lua needs (.*)$/, 'Lua wymaga $1'],
    [/^Line (\d+): (.*)$/, 'Linia $1: $2'],
    [/^Could not open the blocks: (.*)$/, 'Nie udało się otworzyć bloków: $1'],
    [/^Could not translate to (\w+): (.*)\. Fix it first, nothing was changed$/, 'Nie udało się przetłumaczyć na $1: $2. Popraw to najpierw, nic nie zostało zmienione'],
    [/^Translate to (\w+)\?$/, 'Przetłumaczyć na $1?'],
    [/^Translated to (\w+): (.+)\. The old (.+) is in the Recycle Bin$/, 'Przetłumaczono na $1: $2. Stary $3 jest w koszu'],
    [/^Back to (.+)$/, 'Wróć do $1'],
    [/^Move (.+) to the Recycle Bin\?$/, 'Przenieść $1 do kosza?'],
    [/^No mods found for Minecraft (.+)\.$/, 'Nie znaleziono modów dla Minecrafta $1.'],
    [/^Installed (.+) and (\d+) dependencies$/, 'Zainstalowano $1 i $2 zależności'],
    [/^Installed (.+)$/, 'Zainstalowano $1'],
    [/^Addons and imports work in a Minecraft (.+) instance, where the Lua mod runs\.$/, 'Dodatki i biblioteki działają w instancji Minecraft $1, w której działa mod Lua.'],
    [/^Remove "(.+)" from the list\? Its files \(worlds, scripts, mods\) stay on disk\.$/, 'Usunąć „$1” z listy? Jej pliki (światy, skrypty, mody) zostają na dysku.'],
    [/^Remove (.+) from Luancher\? You can add it again later\.$/, 'Usunąć $1 z Luanchera? Możesz je później dodać ponownie.'],
    [/^Lua scripts work only on (.+)\. This version gets Fabric and Modrinth mods\.$/, 'Skrypty Lua działają tylko w $1. Ta wersja dostaje Fabric i mody z Modrinth.'],
    [/^(.+) installed in scripts\/libraries$/, '$1 zainstalowano w scripts/libraries'],
    [/^(.+) moved to the Recycle Bin$/, '$1 przeniesiono do kosza'],
    [/^Launcher data: (.*)$/, 'Dane launchera: $1'],
    [/^Game (\d+)$/, 'Gra $1'],
    [/^Fabric \(latest stable\)$/, 'Fabric (najnowszy stabilny)'],
    [/^(.+) already exists: Enter opens it$/, '$1 już istnieje: Enter go otworzy'],
  ];

  // texts are looked up trimmed, so the tables are kept trimmed too
  const trimDict = d => { const o = {}; for (const k in d) o[k.trim()] = String(d[k]).trim(); return o; };
  const TABLES = { pl: [trimDict(pl), plPatterns] };
  // The English side of every table: the texts (in the order the language files use) and the patterns.
  const KEYS = Object.keys(pl);
  const PATTERNS = plPatterns.map(p => p[0]);

  // add('de', 'Deutsch', [texts in KEYS order], [pattern replacements in PATTERNS order])
  function add(code, name, texts, pats) {
    if (texts.length !== KEYS.length) console.warn('i18n: ' + code + ' has ' + texts.length + ' texts, expected ' + KEYS.length);
    const dict = {};
    KEYS.forEach((k, i) => { if (texts[i] != null) dict[k] = texts[i]; });
    TABLES[code] = [trimDict(dict), PATTERNS.map((re, i) => [re, (pats || [])[i]]).filter(p => p[1] != null)];
    LANGS[code] = name;
    sortLangs();
  }
  function sortLangs() {
    const all = Object.entries(LANGS);
    for (const k of Object.keys(LANGS)) delete LANGS[k];
    all.sort((a, b) => (LANG_ORDER.indexOf(a[0]) + 1 || 99) - (LANG_ORDER.indexOf(b[0]) + 1 || 99));
    for (const [k, v] of all) LANGS[k] = v;
  }

  let lang = localStorage.getItem('luancher.lang') || 'en';

  const SKIP = 'script, style, code, pre, textarea, .markdown, .lua-code, .code-area, .log, .log-line, .logs, #logList, .blocklyDiv, .blockly, .tk-svc, .mod-desc';
  const ORIG = new WeakMap();      // text node -> English text
  const ORIG_ATTR = new WeakMap(); // element -> {attr: English, wrote: {attr: what we set}}
  const WROTE = new WeakMap();     // text node -> the text we set last

  function t(text) {
    if (lang === 'en' || text == null) return text;
    const [dict, pats] = TABLES[lang];
    const s = String(text);
    const trimmed = s.trim();
    if (!trimmed) return s;
    let out = dict[trimmed];
    if (out == null) {
      for (const [re, rep] of pats) if (re.test(trimmed)) { out = trimmed.replace(re, rep); break; }
    }
    if (out == null) return s;
    const lead = s.match(/^\s*/)[0], tail = s.match(/\s*$/)[0];
    return lead + out + tail;
  }

  function skipped(node) {
    const e = node.nodeType === 1 ? node : node.parentElement;
    return !e || !!e.closest(SKIP);
  }

  function doText(n) {
    if (skipped(n)) return;
    const cur = n.nodeValue;
    let orig = ORIG.get(n);
    // the app changed the text since we last wrote it: the new text is the English one
    if (orig == null || (cur !== WROTE.get(n) && cur !== orig)) orig = cur;
    ORIG.set(n, orig);
    const want = t(orig);
    WROTE.set(n, want);
    if (n.nodeValue !== want) n.nodeValue = want;
  }

  function doAttrs(e) {
    if (skipped(e)) return;
    let o = ORIG_ATTR.get(e);
    if (!o) { o = { wrote: {} }; ORIG_ATTR.set(e, o); }
    for (const a of ['placeholder', 'title', 'aria-label']) {
      if (!e.hasAttribute(a)) continue;
      const cur = e.getAttribute(a);
      if (o[a] == null || (cur !== o.wrote[a] && cur !== o[a])) o[a] = cur;
      const want = t(o[a]);
      o.wrote[a] = want;
      if (cur !== want) e.setAttribute(a, want);
    }
  }

  function apply(root) {
    root = root || document.body;
    if (!root) return;
    if (root.nodeType === 3) { doText(root); return; }
    if (root.nodeType !== 1) return;
    doAttrs(root);
    const w = document.createTreeWalker(root, NodeFilter.SHOW_TEXT | NodeFilter.SHOW_ELEMENT);
    let n;
    while ((n = w.nextNode())) {
      if (n.nodeType === 3) doText(n); else doAttrs(n);
    }
  }

  let busy = false;
  const obs = new MutationObserver(list => {
    if (busy) return;
    busy = true;
    try {
      for (const m of list) {
        if (m.type === 'characterData') doText(m.target);
        else if (m.type === 'attributes') doAttrs(m.target);
        else for (const n of m.addedNodes) apply(n);
      }
    } finally { busy = false; }
  });

  function start() {
    if (!LANGS[lang]) lang = 'en';
    apply(document.body);
    obs.observe(document.body, { childList: true, subtree: true, characterData: true, attributes: true, attributeFilter: ['placeholder', 'title', 'aria-label'] });
    document.documentElement.lang = lang;
  }

  function setLang(l) {
    if (!LANGS[l]) return;
    lang = l;
    localStorage.setItem('luancher.lang', l);
    document.documentElement.lang = l;
    busy = true;
    try { apply(document.body); } finally { busy = false; }
  }

  window.I18N = { t, apply, setLang, add, get lang() { return lang; }, LANGS, KEYS };
  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', start); else start();
})();
