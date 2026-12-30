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
    'Game connected': 'Połączono z grą', 'Lua scripts are off for this version.': 'Skrypty Lua są wyłączone w tej wersji.',
    'The Lua mod is built for Minecraft': 'Mod Lua wymaga Minecrafta',
    'with Fabric. This instance plays normally, with Modrinth mods, but without scripts. Create a':
      'z Fabric. Możesz nadal grać z modami z Modrinth. Do skryptów utwórz instancję',
    'instance to use Lua.': 'z Fabric.',
    '.lua files in this instance': 'Skrypty w tej instancji', 'jars in the mods folder': 'Pliki JAR w folderze mods',
    'given to the game': 'dla gry', 'Memory': 'Pamięć', 'Memory:': 'Pamięć:', 'Game version': 'Wersja gry',
    'Fabric': 'Fabric', 'Folders': 'Foldery', 'Game folder': 'Folder gry', 'Worlds': 'Światy', 'Logs': 'Logi',
    'Screenshots': 'Zrzuty ekranu', 'Keys in game': 'Klawisze w grze', 'Script panel and code editor': 'Panel skryptów i edytor kodu',
    'Lua console: logs, errors and a prompt': 'Konsola Lua: logi, błędy i wiersz poleceń',
    'Stops every script and undoes its game changes': 'Zatrzymuje wszystkie skrypty i cofa ich zmiany w grze',
    'Minecraft with Lua 5.1.5 scripts, mods and addons': 'Minecraft ze skryptami Lua 5.1.5, modami i dodatkami',
    'Minecraft with Lua 5.1.5 scripts, Modrinth mods and addons': 'Minecraft ze skryptami Lua 5.1.5, modami z Modrinth i dodatkami',
    'Minecraft 1.21 to 26.3': 'Minecraft od 1.21 do 26.3',
    'Pick the account for PLAY, or press ▶ next to another account to start one more game at the same time.':
      'Wybierz konto domyślne. Aby uruchomić drugą grę, kliknij ▶ obok innego konta.',
    'Start another game with another account': 'Uruchom kolejną grę na innym koncie',
    'Accounts: add, switch, remove, play with more accounts': 'Konta: dodawaj, przełączaj, usuwaj, graj na kilku naraz',
    'Microsoft account': 'Konto Microsoft', 'Offline account': 'Konto offline', 'Offline name': 'Nazwa offline',
    'Offline': 'Offline', 'Use': 'Użyj', 'Use this account for PLAY': 'Ustaw jako konto domyślne',
    'Already playing': 'Gra w toku', 'Start a game with this account now (more games can run at once)': 'Uruchom grę na tym koncie (może działać kilka gier naraz)',
    'Remove this account from Luancher': 'Usuń to konto z Luanchera', 'Remove account': 'Usuń konto',
    'No accounts yet. Add a Microsoft account or an offline name.': 'Nie ma jeszcze kont. Dodaj konto Microsoft albo nazwę offline.',
    'Sign in in the Microsoft window': 'Zaloguj się w oknie Microsoft', 'Signed in as ': 'Zalogowano jako ',
    'Any name for singleplayer and offline servers. 3-16 characters: letters, digits or _.': 'Dowolna nazwa do gry jednoosobowej i serwerów offline. 3-16 znaków: litery, cyfry lub _.',
    'The name must have 3-16 characters: letters, digits or _': 'Nazwa musi mieć 3-16 znaków: litery, cyfry lub _',
    'Set your name': 'Ustaw nazwę', 'Add': 'Dodaj', 'Add an account first': 'Najpierw dodaj konto', 'Unknown account': 'Nieznane konto',
    'No name': 'Bez nazwy',
    // scripts
    'Choose a script': 'Wybierz skrypt', 'Choose or create a script on the left.': 'Wybierz skrypt z listy po lewej lub utwórz nowy.',
    'New script': 'Nowy skrypt', 'New block script (ScratchCode)': 'Nowy skrypt z bloków (ScratchCode)', 'New block script': 'Nowy skrypt z bloków',
    'Run': 'Uruchom', 'Save': 'Zapisz', 'Reset': 'Reset', 'Saved': 'Zapisano', 'Show file': 'Pokaż plik',
    'Move to Recycle Bin': 'Przenieś do kosza', 'Moved to the Recycle Bin': 'Przeniesiono do kosza', 'Move': 'Przenieś',
    'Save and run in game (F5). Every click is a new run': 'Zapisz i uruchom w grze (F5). Każde kliknięcie to nowe uruchomienie',
    'Stop this script and undo its game changes. End in game stops every script': 'Zatrzymaj ten skrypt i cofnij jego zmiany w grze. End w grze zatrzymuje wszystkie skrypty',
    'Stopped, game changes undone': 'Zatrzymano, zmiany w grze cofnięte',
    'Which game gets Run and Clear': 'Wybierz grę dla poleceń Uruchom i Wyczyść', 'All games': 'Wszystkie gry',
    'The language of this script. Picking another one translates the code to it': 'Wybierz język, na który chcesz przetłumaczyć skrypt',
    'mLua: Lua': 'mLua: Lua', 'mPy: Python (PyCode)': 'mPy: Python (PyCode)', 'mBlock: ScratchCode blocks': 'mBlock: bloki ScratchCode',
    'Show the Lua these blocks make': 'Pokaż kod Lua, który tworzą te bloki', 'Click or drag to scroll': 'Kliknij albo przeciągnij, żeby przewinąć',
    'Unsaved changes': 'Niezapisane zmiany', 'Discard': 'Odrzuć', 'Running': 'Działa', 'No Lua scripts': 'Brak skryptów Lua',
    'No scripts yet': 'Nie ma jeszcze skryptów', 'Start the game to run scripts from here': 'Najpierw włącz grę. Potem możesz stąd uruchamiać skrypty.',
    'Saved. In game: Right Shift, then Run': 'Zapisano. W grze: prawy Shift, potem Uruchom',
    'Start the game first, then Run sends the script to it': 'Włącz grę, a następnie kliknij Uruchom (F5).',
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
    'Custom Java (empty = Java from Mojang, recommended)': 'Ścieżka do Javy (puste pole oznacza zalecaną Javę od Mojang)',
    'Hide the launcher while the game runs': 'Ukryj launcher, gdy gra działa', 'Remove from list': 'Usuń z listy',
    'Save settings': 'Zapisz ustawienia', 'Settings saved': 'Zapisano ustawienia', 'Remove instance': 'Usuń instancję',
    'Launcher': 'Launcher', 'Theme': 'Motyw', 'Language': 'Język', 'Custom colour': 'Własny kolor',
    'The theme and the language are for the whole launcher. The theme colour also goes to the game (Luancher menus).':
      'Motyw i język dotyczą całego launchera. Kolor motywu trafia też do gry (menu Luanchera).',
    'This instance': 'Ta instancja',
    // modals and new instance
    'Cancel': 'Anuluj', 'OK': 'OK', 'Name': 'Nazwa', 'My instance': 'Moja instancja', 'Minecraft version': 'Wersja Minecrafta',
    'Mod loader': 'Program ładujący mody', 'Fabric (mods and Lua)': 'Fabric (mody i Lua)', 'Vanilla (no mods)': 'Vanilla (bez modów)',
    'Give it a name': 'Nadaj nazwę', 'Lua scripts, addons and the mod menu work on this version.': 'Skrypty Lua, dodatki i menu modów działają w tej wersji.',
    'Could not load the version list, offline?': 'Nie udało się wczytać listy wersji. Brak internetu?',
    'Vanilla': 'Vanilla', 'Enums': 'Enumy', 'Services': 'Serwisy',
    'Files': 'Pliki', 'INSTALLING…': 'INSTALUJĘ…', 'CLOSE GAME': 'ZAMKNIJ GRĘ', 'PLAYING ELSEWHERE': 'KONTO W UŻYCIU',
    'INSTALL & PLAY': 'ZAINSTALUJ I GRAJ', 'used by PLAY': 'konto domyślne', 'Fabric latest': 'Najnowszy Fabric',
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
    "The look is for the whole launcher. The theme colour also goes to the game (Luancher menus), at once if the game runs.": "Ustawienia wyglądu dotyczą całego launchera. Kolor motywu zmienia się też w menu Luanchera w grze.",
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
    "Run on to the next breakpoint (F8)": "Wznów do następnego punktu przerwania (F8)",
    "Run one line and stop again (F10)": "Wykonaj jedną linię i wstrzymaj skrypt (F10)",
    "End this script": "Zakończ ten skrypt",
    "Breakpoints in this script. Click a line number to add or remove one": "Punkty przerwania w tym skrypcie. Kliknij numer linii, aby dodać lub usunąć",
    "A script is paused at a breakpoint": "Skrypt zatrzymał się w punkcie przerwania",
    "Show": "Pokaż",
    "name.lua, .py, .mblock...": "nazwa.lua, .py, .mblock...",
    "Python scripts need the PyCode addon (Addons tab)": "Skrypty w Pythonie wymagają dodatku PyCode (zakładka Dodatki)",
    "Block scripts need the ScratchCode addon (Addons tab)": "Skrypty z bloków wymagają dodatku ScratchCode (zakładka Dodatki)",
    // Lua AI, downloads, account and mod errors
    "Lua AI": "Lua AI",
    "Chat history": "Historia czatów",
    "New chat": "Nowy czat",
    "Delete chat": "Usuń czat",
    "Open script": "Otwarty skrypt",
    "Last console error": "Ostatni błąd konsoli",
    "Free AI (no key)": "Darmowe AI (bez klucza)",
    "Send the full game console with each message": "Dołączaj całą konsolę gry do każdej wiadomości",
    "Free AI runs on Kilo Gateway. Its model providers may store messages and train on them. Limits depend on current traffic.": "Darmowe AI działa przez Kilo Gateway. Dostawcy modeli mogą zapisywać wiadomości i uczyć na nich modele. Limity zależą od ruchu.",
    "Ask about Luancher code": "Zapytaj o kod Luanchera",
    "Send": "Wyślij",
    "Provider": "Dostawca",
    "OpenAI compatible": "Zgodny z OpenAI",
    "API address": "Adres API",
    "Paste API key": "Wklej klucz API",
    "Remove key": "Usuń klucz",
    "Load models": "Wczytaj modele",
    "Model": "Model",
    "Insert into editor": "Wstaw do edytora",
    "Save as script": "Zapisz jako skrypt",
    "Run in game": "Uruchom w grze",
    "Fix": "Napraw",
    "Review the code before running it.": "Sprawdź kod przed uruchomieniem.",
    "Choose a provider, API key and model in Settings.": "W ustawieniach wybierz dostawcę, podaj klucz API i wybierz model.",
    "Chats stay on disk. Each request sends the full documentation, chat and selected attachments to your provider.": "Czaty są zapisywane na dysku. Każde zapytanie wysyła do dostawcy pełną dokumentację, rozmowę i wybrane załączniki.",
    "Input tokens": "Tokeny wejściowe",
    "Output tokens": "Tokeny wyjściowe",
    "Cache read": "Odczyt z pamięci podręcznej",
    "Cache write": "Zapis do pamięci podręcznej",
    "No matching log entries.": "Brak pasujących wpisów w logu.",
    "Choose a different file name.": "Wybierz inną nazwę pliku.",
    "Use an HTTPS API address. HTTP is only allowed on localhost.": "Użyj adresu HTTPS. HTTP jest dozwolone tylko lokalnie.",
    "Check the API key and provider permissions.": "Sprawdź klucz API i uprawnienia u dostawcy.",
    "Too many requests. Wait a minute, then try again.": "Za dużo zapytań. Odczekaj minutę i spróbuj ponownie.",
    "Context too long. Start a new chat or choose a larger context window.": "Za długi kontekst. Zacznij nowy czat lub wybierz model z większym kontekstem.",
    "Check the API address and select a chat model.": "Sprawdź adres API i wybierz model czatowy.",
    "Connection failed. Check your internet connection and retry.": "Brak połączenia. Sprawdź internet i spróbuj ponownie.",
    "The response was interrupted. Try again.": "Przerwano odpowiedź. Spróbuj ponownie.",
    "Stopped": "Zatrzymano",
    "Cannot save AI data. Check free space and system encryption.": "Nie można zapisać danych AI. Sprawdź miejsce na dysku i szyfrowanie systemowe.",
    "Documentation missing. Reinstall Luancher.": "Brak dokumentacji. Zainstaluj Luanchera ponownie.",
    "AI is busy.": "AI jest zajęte.",
    "Disk full. Free up space and try again.": "Dysk jest pełny. Zwolnij miejsce i spróbuj ponownie.",
    "Cannot write the file. Close the game and check folder permissions.": "Nie można zapisać pliku. Zamknij grę i sprawdź uprawnienia do folderu.",
    "Checksum mismatch. Retry the download.": "Błędna suma kontrolna. Ponów pobieranie.",
    "Incomplete download. Retry to resume.": "Niepełny plik. Ponów próbę, aby wznowić pobieranie.",
    "A required mod is missing or incompatible. Check the Minecraft and Fabric versions.": "Brakuje wymaganego moda lub jest niezgodny. Sprawdź wersje Minecrafta i Fabric.",
    "Enable the required mod first.": "Najpierw włącz wymagany mod.",
    "Select javaw.exe or java.exe, or clear Custom Java to use Mojang Java.": "Wybierz javaw.exe lub java.exe albo wyczyść ścieżkę Javy, aby użyć wersji Mojang.",
    "Java could not start. Check Custom Java and JVM arguments.": "Nie udało się uruchomić Javy. Sprawdź ścieżkę i argumenty JVM.",
    "Session expired. Sign in with Microsoft again.": "Sesja wygasła. Zaloguj się ponownie przez Microsoft.",
    "Microsoft sign-in failed. Try again.": "Logowanie Microsoft nie powiodło się. Spróbuj ponownie.",
    "Unable to secure the login. Check system encryption and sign in again.": "Nie można zabezpieczyć sesji. Sprawdź szyfrowanie systemu i zaloguj się ponownie.",
    "The game closed the connection.": "Gra zamknęła połączenie.",
    "The game sent an incomplete response.": "Gra wysłała niepełną odpowiedź.",
    "Invalid Fabric API download.": "Nieprawidłowy plik Fabric API.",
    "Invalid download range. Retry the download.": "Nieprawidłowy zakres danych. Ponów pobieranie.",
    "Unexpected download response.": "Nieoczekiwana odpowiedź serwera pobierania.",
    "Download exceeds the expected size.": "Plik przekracza oczekiwany rozmiar.",
    "Access denied": "Brak dostępu",
    "Profile changed. Sign in with Microsoft again.": "Profil się zmienił. Zaloguj się ponownie przez Microsoft.",
    "Invalid login response. Try signing in again.": "Nieprawidłowa odpowiedź. Spróbuj zalogować się ponownie.",
    "Create a Lua UI to load a 3D model from scripts/workspace and attach it to my head.": "Stwórz w Lua interfejs do wczytania modelu 3D z scripts/workspace i założenia go na moją głowę.",
    "Unknown service or function": "Nieznany serwis lub funkcja",
    "Response limit reached. Continue to finish the answer.": "Osiągnięto limit odpowiedzi. Kliknij Dalej, aby ją dokończyć.",
    "Microsoft did not return the sign-in state. Start sign-in again.": "Microsoft nie zwrócił identyfikatora sesji logowania. Zaloguj się ponownie.",
    "This Microsoft response belongs to a different sign-in. Start sign-in again.": "Odpowiedź Microsoft nie pasuje do tej sesji logowania. Zaloguj się ponownie.",
    "Login cancelled": "Anulowano logowanie",
    "Undo unavailable. The open script changed.": "Nie można cofnąć operacji. Otwarty skrypt się zmienił.",
    "Thinking…": "Myśli…",
    "Writing…": "Pisze…",
    "Checking the code…": "Sprawdza kod…",
    "Use local files and folders without links or parent paths.": "Użyj lokalnych plików i folderów bez dowiązań i odwołań do katalogów nadrzędnych.",
    "Instance backup": "Kopia instancji",
    "Export folder": "Eksportuj do folderu",
    "Worlds, mods, scripts, packs, screenshots and game settings can contain private data. Keep this copy private.": "Światy, mody, skrypty, paczki, zrzuty ekranu i ustawienia gry mogą zawierać prywatne dane. Nie udostępniaj tej kopii.",
    "Choose a backup folder to create a new instance. Existing instances stay unchanged.": "Wybierz folder kopii, aby utworzyć nową instancję. Istniejące instancje pozostaną bez zmian.",
    "Backup complete": "Utworzono kopię zapasową",
    "Backup cancelled": "Anulowano tworzenie kopii",
    "Instance files changed during backup. Close the game and retry.": "Pliki instancji zmieniły się podczas kopiowania. Zamknij grę i spróbuj ponownie.",
    "No saved instance data yet.": "Ta instancja nie ma jeszcze zapisanych danych.",
    "Choose a backup folder outside the instances folder.": "Wybierz folder kopii poza katalogiem instancji.",
    "Wait for the backup to finish or cancel it.": "Poczekaj na zakończenie kopiowania lub je anuluj.",
    "Free / total RAM": "Wolny / cały RAM",
    "Refresh": "Odśwież",
    "Suggested memory": "Sugerowana pamięć",
    "Apply": "Zastosuj",
    "A JVM argument overrides the memory slider.": "Argument JVM zastępuje ustawienie suwaka pamięci.",
    "System memory may be low. Close other apps or reduce game memory.": "Może zabraknąć pamięci systemowej. Zamknij inne aplikacje lub zmniejsz pamięć gry.",
    "Recent crash reports": "Ostatnie raporty awarii",
    "No crash reports for this instance.": "Brak raportów awarii tej instancji.",
    "Java ran out of memory. Check Settings and reduce packs or render distance.": "Javie zabrakło pamięci. Sprawdź ustawienia i ogranicz liczbę paczek lub zasięg renderowania.",
    "Java is too old for a component. Clear Custom Java or check mod versions.": "Jeden ze składników wymaga nowszej Javy. Wyczyść pole własnej Javy lub sprawdź wersje modów.",
    "Check required mods and their Minecraft and Fabric versions.": "Sprawdź wymagane mody i obsługiwane przez nie wersje Minecrafta i Fabric.",
    "A mod transformation failed. Check recently updated mods for conflicts.": "Nie udało się zastosować zmian moda. Sprawdź, czy ostatnio zaktualizowane mody nie kolidują ze sobą.",
    "OpenGL could not start. Check the graphics driver and disable shaders.": "Nie udało się uruchomić OpenGL. Sprawdź sterownik graficzny i wyłącz shadery.",
    "No clear cause found. Check the report and the last console errors.": "Przyczyna nie jest jednoznaczna. Sprawdź raport i ostatnie błędy konsoli.",
    "Max 16 MTL libraries, 128 materials and 16 textures.": "Maksymalnie 16 bibliotek MTL, 128 materiałów i 16 tekstur.",
    "Max 2048 × 2048 per texture and 4194304 pixels in total.": "Do 2048 × 2048 na teksturę i łącznie 4194304 pikseli.",
    "Use 1–32768 triangles and up to 100000 vertices.": "Użyj od 1 do 32768 trójkątów i do 100000 wierzchołków.",
    "Running the code…": "Uruchamia kod…",
    "Use one MTL file per mtllib line.": "Podaj jeden plik MTL w każdym wierszu mtllib.",
    "Remove options before the PNG path in map_Kd.": "Usuń opcje przed ścieżką PNG w map_Kd.",
    "Incomplete backup. Choose a finished export without INCOMPLETE.": "Niepełna kopia. Wybierz ukończony eksport bez pliku INCOMPLETE.",
    "Choose a backup folder containing instance.json and game.": "Wybierz folder kopii z plikiem instance.json i katalogiem game.",
    "Invalid or unsupported modpack. Choose a Modrinth .mrpack file.": "Nieprawidłowa lub nieobsługiwana paczka. Wybierz plik .mrpack z Modrinth.",
    "The modpack uses a download host that is not allowed.": "Paczka pobiera pliki z niedozwolonego serwera.",
    "This launcher supports Fabric and vanilla modpacks only.": "Ten launcher obsługuje tylko paczki Fabric i vanilla.",
    "Import instance": "Importuj instancję",
    "Modrinth .mrpack": "Modrinth .mrpack",
    "Restore backup": "Przywróć kopię",
    "Only import trusted packs and backups. Mods and scripts can run when you play.": "Importuj tylko zaufane paczki i kopie. Mody i skrypty mogą uruchamiać się podczas gry.",
    "Instance created": "Utworzono instancję",
    "The item changed. Refresh the list and try again.": "Element się zmienił. Odśwież listę i spróbuj ponownie.",
    "Preview unavailable. Open the folder to view this file.": "Podgląd niedostępny. Otwórz folder, aby zobaczyć plik.",
    "No worlds yet. Create one in singleplayer.": "Nie masz jeszcze światów. Utwórz świat w trybie jednoosobowym.",
    "No screenshots yet. Press F2 in game.": "Nie masz jeszcze zrzutów ekranu. Naciśnij F2 w grze.",
    "Open folder": "Otwórz folder",
    "Explain": "Wyjaśnij",
    "Suggested fix": "Proponowana poprawka",
    "Explain this Luancher error and suggest one fix.": "Wyjaśnij ten błąd Luanchera i zaproponuj jedną poprawkę.",
    "Review before sending": "Sprawdź przed wysłaniem",
    "Send this excerpt and the full documentation in a new chat. Remove private details first.": "Wyślij ten fragment i pełną dokumentację w nowej rozmowie. Najpierw usuń prywatne informacje.",
    "No addons available for this instance.": "Brak dodatków dla tej instancji.",
    "No libraries available for this instance.": "Brak bibliotek dla tej instancji.",
    "Advanced Java settings": "Zaawansowane ustawienia Javy",
    "Fixed automatically": "Poprawiono automatycznie",
    "Simplify the GLB rig. Use up to 1024 joints, 64 animations, 2048 channels and 65536 keys.": "Uprość szkielet GLB. Limity to 1024 stawy, 64 animacje, 2048 kanałów i 65536 klatek kluczowych.",
    "A modpack file is unavailable. Try again later or choose another pack version.": "Plik paczki jest niedostępny. Spróbuj później lub wybierz inną wersję paczki.",
    "Fabric or vanilla. Optional and server-only files are skipped.": "Fabric lub vanilla. Pliki opcjonalne i przeznaczone tylko dla serwera są pomijane.",
    "Check OBJ coordinates, face indices and MTL color values.": "Sprawdź współrzędne i indeksy wierzchołków ścian OBJ oraz wartości kolorów w MTL.",
    "Modpack too large. The limits are 1 GiB per file and 8 GiB in total.": "Paczka jest za duża. Limity to 1 GiB na plik i 8 GiB łącznie.",
    "Microsoft omitted the sign-in state. Continue only if this Minecraft profile is yours.": "Microsoft nie zwrócił identyfikatora sesji logowania. Kontynuuj tylko wtedy, gdy to Twój profil Minecraft.",
    "Estimated input tokens": "Szacowana liczba tokenów wejściowych",
    "This may exceed the context limit. Start a new chat or choose a larger model.": "Możesz przekroczyć limit kontekstu. Zacznij nową rozmowę lub wybierz model z większym kontekstem.",
    "Context limit unknown. Check that the model has room for the input and reply.": "Limit kontekstu nieznany. Sprawdź, czy model pomieści wiadomość i odpowiedź.",
    "Search chats": "Szukaj w rozmowach",
    "No matching chats": "Brak pasujących rozmów",
    "Rename chat": "Zmień nazwę rozmowy",
    "Could not load the editor tools. Restart Luancher and try again.": "Nie udało się wczytać narzędzi edytora. Uruchom Luancher ponownie i spróbuj jeszcze raz.",
    "Fix last error": "Popraw ostatni błąd",
    "Fix this Lua error and return the complete script.": "Popraw ten błąd Lua i podaj cały skrypt.",
    "Send this excerpt, this chat and the full documentation. Remove private details first.": "Wyślij ten fragment, tę rozmowę i pełną dokumentację. Najpierw usuń prywatne dane.",
    "Sort mods": "Sortuj mody",
    "Press Esc to leave the editor.": "Naciśnij Esc, aby wyjść z edytora.",
    "Version history": "Historia wersji",
    "Review changes": "Przejrzyj zmiany",
    "Compare with the open Lua script before saving.": "Przed zapisem porównaj z otwartym skryptem Lua.",
    "Restore version": "Przywróć wersję",
    "The script changed on disk. Save your edits under another name and reopen the file.": "Skrypt na dysku się zmienił. Zapisz zmiany pod inną nazwą i otwórz plik ponownie.",
    "Version unavailable. Reopen version history and try again.": "Wersja niedostępna. Otwórz ponownie historię wersji i spróbuj jeszcze raz.",
    "Save your edits first, then review the changes.": "Najpierw zapisz swoje zmiany, potem otwórz porównanie.",
    "No changes to save.": "Brak zmian do zapisania.",
    "Open a Lua script in Scripts first.": "Najpierw otwórz skrypt Lua w zakładce Skrypty.",
    "No versions yet. Saving changes keeps the last 20 versions here.": "Nie ma jeszcze kopii. Przy zapisie zmian zachowujemy tu 20 ostatnich wersji.",
    "Choose a previous version. Restoring it also saves a copy of the current file.": "Wybierz starszą wersję. Przed przywróceniem zapiszemy kopię bieżącego pliku.",
    "Review the complete replacement. Saving does not run the script.": "Przejrzyj zmiany w całym pliku. Zapis nie uruchamia skryptu.",
    "This script runs automatically when the game starts.": "Ten skrypt uruchamia się automatycznie przy starcie gry.",
    "Add account": "Dodaj konto",
    "Choose Microsoft for online play or an offline name for singleplayer.": "Do gry online wybierz konto Microsoft. Do gry solo możesz podać nazwę offline.",
    "The first download needs internet. If interrupted, press Play again to resume.": "Pierwsze pobranie wymaga internetu. Jeśli zostanie przerwane, naciśnij ponownie Graj, aby je wznowić.",
    "Try again": "Spróbuj ponownie",
    "Too many requests. Wait a minute and try again.": "Za dużo żądań. Poczekaj minutę i spróbuj ponownie.",
    "Download unavailable. Check your connection and try again later.": "Pobieranie niedostępne. Sprawdź połączenie i spróbuj ponownie później.",
    "This Microsoft account has no Xbox profile yet. Sign in once at xbox.com, then try again.": "To konto Microsoft nie ma jeszcze profilu Xbox. Zaloguj się na xbox.com i spróbuj ponownie.",
    "Xbox Live is unavailable in your region. Check your account region on xbox.com.": "Xbox Live jest niedostępny w Twoim regionie. Sprawdź region konta na xbox.com.",
    "This account needs adult verification on xbox.com.": "To konto wymaga weryfikacji osoby dorosłej na xbox.com.",
    "Ask an adult to add this account to a Microsoft family first.": "Poproś dorosłego o dodanie tego konta do rodziny Microsoft.",
    "Xbox sign-in failed. Check your profile on xbox.com and try again.": "Logowanie Xbox nie powiodło się. Sprawdź profil na xbox.com i spróbuj ponownie.",
    "No Minecraft profile found. Choose an account with Minecraft Java Edition.": "Nie znaleziono profilu Minecraft. Wybierz konto z Minecraft Java Edition.",
    "Fabric is unavailable for this version. Choose another Minecraft version or use Vanilla.": "Fabric jest niedostępny dla tej wersji. Wybierz inną wersję Minecrafta lub Vanilla.",
    "Minecraft version unavailable. Check your connection or choose another version.": "Wersja Minecrafta niedostępna. Sprawdź połączenie lub wybierz inną wersję.",
    "Java is unavailable. Reconnect or select a compatible Java in Settings.": "Java jest niedostępna. Połącz się z internetem lub wybierz zgodną Javę w ustawieniach.",
    "Download size mismatch. Retry the download.": "Pobrany plik ma nieprawidłowy rozmiar. Pobierz go ponownie.",
    "Unsafe or repeated download redirect. Check the source and retry.": "Niebezpieczne lub powtarzające się przekierowanie pobierania. Sprawdź źródło i spróbuj ponownie.",
    "The provider declined this request. Edit your prompt and send it again.": "Dostawca odrzucił prośbę. Zmień treść i wyślij ponownie.",
    "Only Lua blocks can run here.": "Tu można uruchamiać tylko bloki Lua.",
    "Show or hide chats": "Pokaż lub ukryj czaty",
    "Breakpoint": "Punkt przerwania",
    "Condition": "Warunek",
    "F9 toggles a breakpoint. Shift+F9 edits its condition.": "F9 przełącza punkt przerwania. Shift+F9 edytuje warunek.",
    "Leave blank for a normal breakpoint. F9 removes the breakpoint.": "Zostaw puste pole, aby ustawić zwykły punkt. F9 usuwa punkt przerwania.",
    "Use a variable, not flag, or a comparison such as count >= 5. Limit 256 characters.": "Wpisz zmienną, not flag lub porównanie, np. count >= 5. Maksymalnie 256 znaków.",
    "Profile": "Profiluj",
    "Save and run with profiling (Shift+F5)": "Zapisz i uruchom z profilowaniem (Shift+F5)",
    "Function": "Funkcja",
    "Resumes": "Wznowienia",
    "Total (ms)": "Łącznie (ms)",
    "Mean (ms)": "Średnio (ms)",
    "Max (ms)": "Maks. (ms)",
    "No callbacks recorded. Refresh after a callback runs.": "Jeszcze nie zarejestrowano wywołań. Odśwież wyniki po wykonaniu funkcji.",
    "Choose one game to profile.": "Wybierz jedną grę do profilowania.",
    "Update the Lua mod and restart the game to use this feature.": "Aby użyć tej funkcji, zaktualizuj mod Lua i uruchom grę ponownie.",
    "Resume the paused script before profiling.": "Przed profilowaniem wznów zatrzymany skrypt.",
    "No such execution": "Wynik jest już niedostępny. Uruchom profilowanie ponownie.",
    "Estimated input exceeds the context limit. Choose a larger model before sending.": "Szacowany rozmiar danych przekracza limit kontekstu. Wybierz model z większym kontekstem przed wysłaniem.",
    "Send anyway": "Wyślij mimo to",
    "Script code": "Kod skryptu",
    "Code suggestions": "Podpowiedzi kodu",
    "Filter installed mods": "Filtruj zainstalowane mody",
    "Open example hello.lua": "Otwórz przykład hello.lua",
    "Enter a world and click Run (F5) to see coordinates and health. Reset stops all scripts.": "Wejdź do świata i kliknij Uruchom (F5), żeby zobaczyć współrzędne i zdrowie. Reset zatrzyma wszystkie skrypty.",
    "Waiting for the Lua mod to connect. If Run stays disabled, check the Console.": "Czekam na połączenie z modem Lua. Jeśli przycisk Uruchom pozostaje nieaktywny, sprawdź Konsolę.",
    "Press Enter to create the script.": "Naciśnij Enter, żeby utworzyć skrypt.",
    "Create a Lua panel with a button to show or hide my coordinates.": "Stwórz panel w Lua z przyciskiem do pokazywania i ukrywania moich współrzędnych.",
    "Show a local notification when a chat message mentions my name. Do not send a reply.": "Pokaż mi powiadomienie, gdy ktoś wspomni moją nazwę na czacie. Nie wysyłaj odpowiedzi.",
    "Shorten the draft to make room for this example.": "Skróć szkic, żeby zmieścić ten przykład.",
    "Profile closed because the script was moved or deleted.": "Panel profilowania zamknięto, bo skrypt przeniesiono lub usunięto.",
    "Uncached input": "Zwykłe tokeny wejściowe",
    "Checking the version": "Sprawdzanie wersji",
    "Game assets (sounds, languages)": "Zasoby gry (dźwięki i języki)",
    "Ready": "Gotowe",
    "✓ No syntax errors": "✓ Składnia poprawna",
    "Mod author": "Autor moda",
    "Enable the addon for this instance and translate the script?": "Włączyć dodatek w tej instancji i przetłumaczyć skrypt?",
    "Replace the existing file with the translated script?": "Zastąpić istniejący plik przetłumaczonym skryptem?",
    "The old file will go to the Recycle Bin. Use Undo to restore it.": "Poprzedni plik trafi do Kosza. Przywrócisz go przyciskiem Cofnij.",
    "Lua blocks kept": "Zachowane bloki Lua",
    "Green accent": "Zielony",
    "Yellow accent": "Żółty",
    "Orange accent": "Pomarańczowy",
    "Red accent": "Czerwony",
    "Pink accent": "Różowy",
    "Purple accent": "Fioletowy",
    "Blue accent": "Niebieski",
    "Cyan accent": "Turkusowy",
    "White accent": "Biały",
    "Grey accent": "Szary",
    "Some settings, accounts or instances could not be read. The original is backed up. Review the list, then click Continue to save what was recovered.": "Części ustawień, kont lub instancji nie udało się odczytać. Oryginał ma kopię zapasową. Sprawdź listę i kliknij „Kontynuuj”, aby zapisać odzyskane dane.",
    "Another copy may be saving. Your files are unchanged. Wait two minutes, then click Reload.": "Druga kopia programu może zapisywać dane. Pliki pozostały bez zmian. Odczekaj dwie minuty i kliknij „Wczytaj ponownie”.",
    "Cannot read settings. Your files are unchanged. Check folder permissions, then click Reload.": "Nie można odczytać ustawień. Pliki pozostały bez zmian. Sprawdź uprawnienia do folderu i kliknij „Wczytaj ponownie”.",
    "Settings changed on disk. Your saved data is safe. Click Reload to use the latest settings.": "Ustawienia zmieniły się na dysku. Zapisane dane są bezpieczne. Kliknij „Wczytaj ponownie”, aby użyć najnowszych ustawień.",
    "An interrupted save was backed up. Check your accounts and instances.": "Zachowano kopię przerwanego zapisu. Sprawdź konta i instancje.",
    "AI settings are damaged. The original is backed up. Click Continue to set up AI again.": "Ustawienia AI są uszkodzone. Zachowano kopię oryginału. Kliknij „Kontynuuj”, aby ponownie skonfigurować AI.",
    "Chat history is damaged. The original is backed up. Click Continue to start a new history.": "Historia rozmów jest uszkodzona. Zachowano kopię oryginału. Kliknij „Kontynuuj”, aby zacząć nową historię.",
    "An interrupted AI save was backed up. You can keep using AI.": "Zachowano kopię przerwanego zapisu AI. Możesz dalej korzystać z AI.",
    "AI data changed on disk. Your saved data is safe. Click Reload to see the latest version.": "Dane AI zmieniły się na dysku. Zapisane dane są bezpieczne. Kliknij „Wczytaj ponownie”, aby zobaczyć najnowszą wersję.",
    "This script version is damaged. Keep the backup and choose another version.": "Ta wersja skryptu jest uszkodzona. Zachowaj kopię i wybierz inną wersję.",
    "Invalid display settings were reset. Your original settings are backed up.": "Przywrócono domyślne wartości błędnych ustawień wyglądu. Zachowano kopię poprzednich ustawień.",
    "Some chats could not be read. The original is backed up. You can use the remaining chats.": "Nie udało się odczytać niektórych rozmów. Zachowano kopię oryginału. Pozostałe rozmowy są dostępne.",
    "Could not make a backup. Saving is paused. Free up space or check permissions, then click Reload.": "Nie udało się utworzyć kopii. Zapis wstrzymano. Zwolnij miejsce lub sprawdź uprawnienia i kliknij „Wczytaj ponownie”.",
    "Reload": "Wczytaj ponownie",
    "Continue with recovered data": "Kontynuuj z tym, co się udało odczytać",
    "Save your script before reloading settings. Your edits are still in the editor.": "Zapisz skrypt przed ponownym wczytaniem ustawień. Twoje zmiany nadal są w edytorze.",
    "Local changes kept. Rename the file in the scripts folder before reinstalling.": "Zachowano Twoje zmiany. Przed ponowną instalacją zmień nazwę pliku w folderze scripts.",
    "Show previous version": "Pokaż poprzednią wersję",
    "Close this launcher, then open the selected Luancher.exe to use the previous version.": "Zamknij launcher i otwórz zaznaczony plik Luancher.exe, aby wrócić do poprzedniej wersji.",
    "The previous version could not be verified. Your current version is unchanged.": "Nie udało się sprawdzić poprzedniej wersji. Obecna wersja pozostała bez zmian.",
    "No API credit left. Add credit with your provider or switch providers in Settings.": "Brak środków na korzystanie z API. Doładuj konto u dostawcy lub zmień dostawcę w Ustawieniach.",
    "Sorry, I can only help with Luancher code.": "Przykro mi, mogę pomóc tylko z kodem Luanchera.",
    "Running in game. End in game stops it.": "Działa w grze. End w grze zatrzymuje kod.",
    "Reading public source code…": "Czyta publiczny kod źródłowy…",
    "Methods learned from": "Metody poznane z",
    "Some scripts could not be updated. Check file permissions and links, then reopen Scripts to retry.": "Nie udało się zaktualizować części skryptów. Sprawdź uprawnienia do plików i dowiązania, a potem ponownie otwórz Skrypty.",
    "File unavailable": "Plik niedostępny",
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
    [/^Translated to (\w+): (.+)\. The old (.+) is in the Recycle Bin$/, 'Przetłumaczono na $1: $2. Poprzedni plik $3 jest w koszu'],
    [/^Back to (.+)$/, 'Przywrócono $1'],
    [/^Move (.+) to the Recycle Bin\?$/, 'Przenieść $1 do kosza?'],
    [/^No mods found for Minecraft (.+)\.$/, 'Nie znaleziono modów dla Minecrafta $1.'],
    [/^Installed (.+) and (\d+) dependencies$/, 'Zainstalowano $1 i $2 zależności'],
    [/^Installed (.+)$/, 'Zainstalowano $1'],
    [/^Addons and imports work in a Minecraft (.+) instance, where the Lua mod runs\.$/, 'Dodatki i biblioteki działają w instancji Minecraft $1, w której działa mod Lua.'],
    [/^Remove "(.+)" from the list\? Its files \(worlds, scripts, mods\) stay on disk\.$/, 'Usunąć „$1” z listy? Jej pliki (światy, skrypty, mody) zostają na dysku.'],
    [/^Remove (.+) from Luancher\? You can add it again later\.$/, 'Usunąć $1 z Luanchera? Możesz je później dodać ponownie.'],
    [/^Lua scripts work only on (.+)\. This version gets Fabric and Modrinth mods\.$/, 'Skrypty Lua działają tylko w $1. W tej wersji możesz korzystać z Fabric i modów z Modrinth.'],
    [/^(.+) installed in scripts\/libraries$/, '$1 zainstalowano w scripts/libraries'],
    [/^(.+) moved to the Recycle Bin$/, '$1 przeniesiono do kosza'],
    [/^Launcher data: (.*)$/, 'Dane launchera: $1'],
    [/^Game (\d+)$/, 'Gra $1'],
    [/^Fabric \(latest stable\)$/, 'Fabric (najnowszy stabilny)'],
    [/^(.+) already exists: Enter opens it$/, '$1 już istnieje: Enter go otworzy'],
  ];

  // texts are looked up trimmed, so the tables are kept trimmed too
  const trimDict = d => { const o = Object.create(null); for (const k in d) o[k.trim()] = String(d[k]).trim(); return o; };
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

  let lang = 'en';
  try { lang = localStorage.getItem('luancher.lang') || lang; } catch { /* session only */ }

  const SKIP = 'script, style, code, pre, textarea, .markdown, .lua-code, .code-area, .log, .log-line, .logs, #logList, .blocklyDiv, .blockly, .tk-svc, .mod-desc, .ai-text, #aiModel option, #aiHistory option, #aiDestination, #galleryList button, #galleryHint .file-name';
  const ORIG = new WeakMap();      // text node -> English text
  const ORIG_ATTR = new WeakMap(); // element -> {attr: English, wrote: {attr: what we set}}
  const WROTE = new WeakMap();     // text node -> the text we set last

  function t(text) {
    if (lang === 'en' || text == null) return text;
    const [dict, pats] = TABLES[lang];
    const s = String(text);
    const trimmed = s.trim();
    if (!trimmed) return s;
    let out = dict[trimmed] ?? dict[trimmed.replace(/\s+/g, ' ')];
    if (out == null) {
      for (const [re, rep] of pats) if (re.test(trimmed)) { out = trimmed.replace(re, rep); break; }
    }
    if (out == null) return s;
    const lead = s.match(/^\s*/)[0], tail = s.match(/\s*$/)[0];
    return lead + out + tail;
  }

  function skipped(node) {
    const e = node.nodeType === 1 ? node : node.parentElement;
    return !e || (!e.closest('#aiPrompt, .log .empty, .log button') && !!e.closest(SKIP));
  }

  // Most rows are user data or icons. Only walk the ancestor chain when
  // a translation would actually change a text node or attribute.
  function doText(n) {
    const cur = n.nodeValue;
    if (!cur.trim() || (lang === 'en' && !ORIG.has(n))) return;
    if (cur.length > 1024 && skipped(n)) return;
    const orig = WROTE.get(n) === cur ? ORIG.get(n) : cur;
    const want = t(orig);
    if (cur === want || skipped(n)) return;
    if (n.parentElement.closest('.inst-name, #instanceName, .account-row .who b, [data-verbatim]')) return;
    ORIG.set(n, orig);
    WROTE.set(n, want);
    n.nodeValue = want;
  }

  function doAttrs(e) {
    let o = ORIG_ATTR.get(e);
    if (lang === 'en' && !o) return;
    for (const a of ['placeholder', 'title', 'aria-label']) {
      const cur = e.getAttribute(a);
      if (cur == null) continue;
      const orig = o?.wrote[a] === cur ? o[a] : cur;
      const want = t(orig);
      if (cur === want) continue;
      if (e.id !== 'codeArea' && (e.hasAttribute('data-verbatim') || skipped(e))) return;
      if (!o) { o = { wrote: {} }; ORIG_ATTR.set(e, o); }
      o[a] = orig;
      o.wrote[a] = want;
      e.setAttribute(a, want);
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
    if (!Object.hasOwn(LANGS, lang)) lang = 'en';
    apply(document.body);
    obs.observe(document.body, { childList: true, subtree: true, characterData: true, attributes: true, attributeFilter: ['placeholder', 'title', 'aria-label'] });
    document.documentElement.lang = lang;
  }

  function setLang(l) {
    if (!Object.hasOwn(LANGS, l)) return;
    lang = l;
    try { localStorage.setItem('luancher.lang', l); } catch { /* session only */ }
    document.documentElement.lang = l;
    busy = true;
    try { apply(document.body); } finally { busy = false; }
  }

  window.I18N = { t, apply, setLang, add, get lang() { return lang; }, LANGS, KEYS };
  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', start); else start();
})();
