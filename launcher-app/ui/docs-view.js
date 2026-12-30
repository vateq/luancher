'use strict';
// A single detail pane keeps highlighting, editors and listeners proportional to the visible content.
(function () {
  // Local search vocabulary only. Keep the actual signatures and examples in English.
  const tasks = {
    'Enum.Packet': 'pakiet czat nazwy typy',
    'Services.PlayerService.SetFly': 'flight fly flying enable disable latanie latac latania latam fruwanie wlacz wylacz wlaczyc wylaczyc',
    'Services.PlayerService.SetFlySpeed': 'predkosc szybkosc szybsze lot lotu latania speed flight flying',
    'Services.PlayerService.SetSpeed': 'chodzenie chodzenia szybsze szybciej bieg bieganie biegu predkosc gracza ruchu walk faster speed',
    'Services.PlayerService.SetNoFall': 'obrazenia obrazen od upadek upadku wysokosci brak bez wylacz wylaczyc fall damage prevent',
    'Services.PlayerService.GetHealth': 'read player hp health hearts zycie zycia zdrowie zdrowia serca serc gracza ile sprawdz odczytaj',
    'Services.PlayerService.GetHunger': 'poziom glod glodu jedzenie jedzenia hunger food pasek',
    'Services.PlayerService.GetVelocity': 'wektor predkosci predkosc gracza ruchu velocity speed vector',
    'Services.PlayerService.Jump': 'jump skocz skoczyc podskok skok',
    'Services.PlayerService.LeftClick': 'auto autoklik klikanie klik klikac klikaj klikniecie lewy przycisk myszy automatyczne autoclick autoclicker automatic left click',
    'Services.PlayerService.RightClick': 'klik kliknij prawy przycisk myszy ppm right click',
    'Services.ChatService.Send': 'wyslij wyslac napisz wpisz czat czacie wiadomosc tekst chat send message',
    'Services.ChatService.MessageReceived': 'odbierz otrzymano odbieranie odczyt czatu czacie wiadomosc wiadomosci chat incoming received',
    'Services.ChatService.RunCommand': 'komenda komende wykonaj wpisz uruchom wyslij command run execute',
    'Services.ChatService.RequestCommandSuggestions': 'podpowiedzi sugestie komend komendy uzupelnianie autocomplete suggestions',
    'Services.ChatService.OnMessageDeleted': 'usuniecie usunieta skasowana wiadomosci wiadomosc czat deleted',
    'Services.Blocks.GetTargetBlock': 'blok cel celownik celownikiem patrze patrzysz patrzy widze under crosshair looking at target block',
    'Services.Blocks.GetBlock': 'blok nogami ponizej pod odczytaj sprawdz pozycja wspolrzedne block below feet',
    'Services.Blocks.GetSignals': 'sygnal sygnaly moc zasilanie poziom redstone power',
    'Services.EntityService.GetNearest': 'najblizszy najblizsza najblizszego mob moba przeciwnik zwierze istota nearest mob creature',
    'Services.ItemService.GetHeldItem': 'przedmiot reku rece dloni trzymany trzymam trzyma gracz hand held item',
    'Services.InventoryService.GetInventory': 'plecak plecaku ekwipunek ekwipunku przedmioty lista pokaz sprawdz zawartosc inventory bag',
    'Services.InventoryService.GetContainerItems': 'skrzynia skrzyni skrzynce zawartosc przedmioty otwartej chest contents inside container',
    'Services.FileService.WriteFile': 'zapis zapisz zapisac tekst plik pliku write save file',
    'Services.FileService.ReadFile': 'odczyt odczytaj odczytac czytaj wczytaj plik pliku read load file',
    'Services.HttpService.HttpGet': 'pobierz pobrac strone www strony internetu link url web download',
    'Services.RunService.Heartbeat': 'tick ticku cyklicznie petla kazdy kazdym kazdego game tick every',
    'Services.RunService.OnFrame': 'klatka klatke klatki kazda kazdej renderowanie every frame',
    'Services.RunService.GetScriptProfile': 'profil profilowanie wydajnosc obciazenie laguje skrypt skryptu wolny powolny czas profile script slow lag performance',
    'Services.WaypointService.Add': 'dodaj dodawanie ustaw zapisz punkt znacznik waypoint marker',
    'Services.CameraService.SetFreecam': 'wolna swobodna kamera kamere kamera free camera freecam',
    'Services.RenderService.SetFullbright': 'jasnosc jasno widzenie ciemnosci nocy nocne darkness night brightness',
    'Services.SoundService.Play': 'dzwiek dzwieku odtworz odtworzyc zagraj play sound',
    'Services.ModelService.Load': 'plik glb obj wear put equip attach import load add dodac wlozyc dodaj 3d model hat head helmet zalozyc zaloz zakladac wczytaj wczytac modelu glowe glowie czapke kask pliku',
    'Model:AttachTo': 'attach wear equip przypnij zalozyc przymocowac model glowe glowie reke postaci',
    'Recipes.Model:PlayAnimation': 'animate play animation spin animacja animacje animowac modelu odtworz',
    'Recipes.Packet:Hold': 'packets hold later wstrzymaj pakiety wyslij pozniej',
    'Recipes.PacketService.Create': 'packet send build create pakiet wyslij stworz',
    hookfunction: 'hook packet cancel delay hak hakowac pakiet anuluj opoznij',
    'Packet:Cancel': 'cancel stop block packet zatrzymaj anuluj zablokuj pakiet hookfunction',
    'Packet:Delay': 'delay lag packet opoznij opoznic pakiet hookfunction',
    'Recipes.Recipe.Settings': 'save settings config zapisz zapis zapisac ustawienia ustawien konfiguracje',
    'Recipes.Recipe.ToggleMenu': 'build make create menu toggle switches switch zrob zrobic stworz stworzyc przelacznik przelacznikami',
    'Recipes.Recipe.Hud': 'show display coordinates hud wyswietl pokaz pozycje wspolrzedne ekranie',
    'Recipes.Recipe.Chat': 'respond chat message reakcja reaguj reagowac czat wiadomosc czacie',
    'Recipes.InventoryService.OnSlotChanged': 'watch slot inventory obserwuj obserwowac zmiana slotu ekwipunku',
    'Recipes.HttpService.Request': 'cancel http request anulowanie anuluj anulowac zadanie zadania',
    'Services.PlayerService.GetPosition': 'get read position coordinates gdzie jestem polozenie odczyt odczytac pobrac pozycji pozycje gracza wspolrzedne',
    'Services.InventoryService.GetMenuState': 'open screen menu slots read ekranie ekran ekranu zawartosc odczyt sloty okna',
    'Services.InventoryService.GetStation': 'lectern page read book stacja stacji pulpit pulpicie ksiazka ksiazke strone odczyt odczytac',
    'Services.InventoryService.SetCrafterSlot': 'enable disable crafter slot wylaczyc wlaczyc automatu',
    'Services.InventoryService.SelectBundleItem': 'select bundle item wybierz wybrac przedmiot sakiewki mieszka',
    'Services.CraftingService.GetRecipeGrid': 'crafting recipe grid ingredients uklad skladniki skladnikow receptury przepis przepisu',
    'Services.PlayerService.GetAdvancements': 'read achievements advancements postepy osiagniecia gracza',
    'Libraries.panels.Window:Every': 'refresh update window winEvery odswiezaj odswiezac okno okna',
    'Libraries.panels.Window:CloseButton': 'close window button winCloseButton zamknij zamknac okno przycisk',
  };
  const fold = s => s.toLowerCase().normalize('NFD').replace(/[\u0300-\u036f]/g, '').replace(/ł/g, 'l');
  const clean = s => fold(s).replace(/^services\./, '').replace(/[^a-z0-9_]/g, '');
  const words = s => fold(s.replace(/([a-z])([A-Z])/g, '$1 $2')).split(/[^a-z0-9_]+/).filter(Boolean);
  const fillers = new Set('jak moge sie na w z do mi dla i co mam jaki jaka jakie jest dlaczego prosze how do to a an on my the can what is in this am'.split(' '));
  function near(a, b) {
    // At most one insertion, deletion, replacement or adjacent transposition.
    if (a.length < 4 || Math.abs(a.length - b.length) > 1) return false;
    let i = 0;
    while (i < a.length && a[i] === b[i]) i++;
    if (a.length !== b.length) return a.length > b.length
      ? a.slice(i + 1) === b.slice(i) : a.slice(i) === b.slice(i + 1);
    return a.slice(i + 1) === b.slice(i + 1) ||
      (a[i] === b[i + 1] && a[i + 1] === b[i] && a.slice(i + 2) === b.slice(i + 2));
  }
  function index(entry) {
    entry.id = clean(entry.key);
    entry.short = clean(entry.name);
    entry.tasks = new Set(fold(tasks[entry.key] || '').split(' ').filter(Boolean));
    entry.tokens = [...new Set([entry.id, entry.short, clean(entry.group), ...words(entry.key), ...entry.tasks])];
    const body = entry.hasSetup ? entry.example.slice(entry.example.indexOf('\n') + 1) : entry.example;
    entry.hay = fold([entry.key, entry.desc, body, entry.sig, entry.type, entry.changeType, entry.payloadTypes].join(' '));
    if (entry.members) entry.ids = new Set(entry.members.map(m => m.id));
    return entry;
  }
  function search(entries, query, messages = []) {
    const normalized = fold(query).trim().replace(/\s+/g, ' ');
    // A copied log may contain a timestamp, file, line, dynamic details and a stack trace.
    if (normalized.length >= 10) {
      const match = messages.filter(e => normalized.includes(e.message) && entries.includes(e));
      if (match.length) return match.sort((a, b) => b.message.length - a.message.length);
    }
    const input = normalized.split(' ').filter(Boolean);
    const keywords = input.length > 1 ? input.filter(term => !fillers.has(clean(term))) : input;
    const terms = (keywords.length ? keywords : input).map(raw => ({ raw, q: clean(raw) }));
    if (!terms.length) return entries;
    // Reuse the edit-distance result for tokens shared by a whole service.
    const scores = [];
    const matches = terms.map(({ q }) => {
      const memo = new Map();
      return word => {
        if (Math.abs(q.length - word.length) > 1) return false;
        if (!memo.has(word)) memo.set(word, near(q, word));
        return memo.get(word);
      };
    });
    for (const entry of entries) {
      let score = 0;
      for (let i = 0; i < terms.length; i++) {
        const { raw, q } = terms[i];
        const member = entry.ids && q.startsWith(entry.id) ? q.slice(entry.id.length) : q;
        if (q && (entry.short === q || entry.id === q)) score += 100;
        else if (q && entry.short.startsWith(q)) score += 70;
        else if (q && entry.ids?.has(member)) score += 65;
        else if (q && entry.id.includes(q)) score += 50;
        else if (q && entry.tasks.has(q)) score += 56;
        else if (entry.hay.includes(raw)) score += 10;
        else if (q.length >= 4 && entry.tokens.some(matches[i])) score += 25;
        else if (member.length >= 4 && entry.members?.some(m => near(member, m.id))) score += 20;
        else { score = 0; break; }
      }
      if (score) scores.push({ entry, score });
    }
    return scores.sort((a, b) => b.score - a.score).map(row => row.entry);
  }
  function catalog(data) {
    const entries = [];
    for (const [service, groups] of [[true, data.services], [false, data.classes]]) {
      for (const group of groups) {
        const owner = (service ? 'Services.' : '') + group.name;
        for (const item of group.items) {
          const key = owner + (item.sep || '.') + item.name;
          let kind = item.kind || 'method';
          if (kind === 'field' && ['Signal', 'event'].includes(item.type)) kind = 'event';
          const receiver = !service && (item.sep === ':' || item.kind === 'field') ? key[0].toLowerCase() + key.slice(1) : key;
          const args = service ? item.params : (item.desc?.match(/event \(([^)]*)\)/)?.[1] || '');
          const sig = receiver + (kind === 'event' ? ':Connect(function(' + args + ') end)'
            : ['fn', 'method'].includes(kind) ? '(' + item.params + ')' : '');
          entries.push(index({ ...item, key, kind, sig, group: group.name, about: group.about }));
        }
      }
    }
    for (const item of data.globals || []) {
      entries.push(index({ ...item, key: item.name, kind: 'fn', sig: item.name + '(' + item.params + ')', group: 'Global functions' }));
    }
    for (const e of data.enums || []) {
      const name = typeof e === 'string' ? e : e.name;
      const key = 'Enum.' + name, values = data.enumMembers?.[name];
      const names = values ? Object.keys(values) : data.registryMembers?.[name];
      const members = names?.map(label => ({ label, id: clean(label), value: values?.[label] }));
      const desc = members ? (values ? 'Select a member to copy its path.' :
        'Minecraft 26.3 names. Select a member to copy its path. Execute to inspect the live registry.')
        : 'Live registry. Execute the sample to inspect the first ten entries in the current game.';
      const example = data.enumExamples?.[name];
      const entry = index({ key, name, sig: key, group: 'Enums', kind: 'enum', desc, example, members });
      if (members) entry.hay += ' ' + members.map(m => m.id + ' ' + (m.value || '')).join(' ').toLowerCase();
      entries.push(entry);
    }
    for (const lib of data.libraries || []) {
      const key = 'Libraries.' + lib.name;
      const children = (lib.items || []).map(item => index({ ...item, key: key + '.' + item.name,
        group: 'Library · ' + lib.name, kind: 'library', sig: item.signature, parentKey: key }));
      entries.push(index({ key, name: lib.name, sig: 'require("' + lib.name + '")', group: 'Libraries', kind: 'library',
        desc: lib.about + ' Install under Addons → Libraries before executing.', example: lib.example, children,
        about: children.length ? '' : lib.functions.join(' · ') }), ...children);
    }
    for (const recipe of data.recipes || []) {
      entries.push(index({ ...recipe, key: 'Recipes.' + recipe.key, kind: 'recipe', group: 'Recipes',
        name: recipe.title, sig: recipe.title, desc: recipe.text }));
    }
    // The Guide and handbook use this same Markdown table. No second message catalog.
    const section = data.guide.split('### Common errors')[1]?.split('\n## ')[0] || '';
    for (const [, title, cause, fix] of section.matchAll(/^\| `([^`]+)` \| ([^|\n]+) \| ([^|\n]+) \|$/gm)) {
      entries.push(index({ key: 'Errors.' + title, name: title, sig: title, title, kind: 'error',
        group: 'Common errors', message: fold(title), desc: cause + ' ' + fix, cause, fix }));
    }
    return entries;
  }

  if (typeof window === 'undefined' && typeof module === 'object') {
    module.exports = { catalog, search };
    return;
  }

  // A null PID normally means the only game. A second game can connect between
  // the last target refresh and a click. Never let successive requests switch games.
  async function targets(bridge, game) {
    if (!game.up || !game.id) throw new Error('Start a Lua-enabled game first.');
    const connected = await bridge.list(game.id);
    const games = connected.filter(g => game.pid == null || game.pid === 'all' || game.pid === g.pid);
    if (!games.length) throw new Error('No connected game for this selection.');
    if (game.pid == null && games.length > 1) throw new Error('Select a game before continuing.');
    if (games.some(g => !Number.isSafeInteger(g.pid) || g.pid < 1)) throw new Error('Game process ID unavailable.');
    return games;
  }

  // /eval only acknowledges submission. Console output arrives via /logs, whose cursor is per game.
  async function execute(bridge, game, code, show, delay = ms => new Promise(resolve => setTimeout(resolve, ms))) {
    const { id } = game;
    const games = await targets(bridge, game);
    const lines = [], cursors = [];
    let failed = false;
    for (const g of games) {
      const page = await bridge.logs(id, 0, g.pid);
      cursors.push({ pid: g.pid, next: page.next, tag: games.length > 1 ? '[' + (g.player || g.pid) + '] ' : '' });
    }
    for (const c of cursors) {
      const reply = await bridge.eval(id, code, c.pid);
      if (reply?.ok === false) throw new Error(reply.error || 'The game rejected the example.');
    }
    for (let pass = 0; pass < 7; pass++) {
      if (pass) await delay(pass <= 2 ? 150 : 500);
      for (const c of cursors) {
        const page = await bridge.logs(id, c.next, c.pid);
        c.next = page.next;
        for (const row of page.entries) {
          if (row.source !== 'console' || row.level === 'input') continue;
          failed ||= row.level === 'error';
          lines.push(c.tag + (row.level === 'info' ? '' : row.level + ' · ') + String(row.text).slice(0, 1500));
          if (lines.length > 30) lines.shift();
        }
      }
      if (lines.length) show(lines.join('\n'), failed);
    }
    if (!lines.length) show('Sent. No console output yet. Check Console for delayed results.', false);
  }

  window.createDocsView = function ({ api, el, $, icon, toast, errText, isActive, game }) {
    const ref = $('docRef'), body = $('docBody'), input = $('docSearch'), list = $('docToc');
    const kind = $('docKind'), collection = $('docList');
    const read = key => {
      try {
        const value = JSON.parse(localStorage.getItem('docs.' + key));
        if (Array.isArray(value)) return value.filter(v => typeof v === 'string');
      } catch { /* use in-memory state when storage is disabled */ }
      return [];
    };
    const persist = (key, value) => {
      try { localStorage.setItem('docs.' + key, JSON.stringify(value)); } catch { /* session only */ }
    };
    const favorites = new Set(read('favorites'));
    let recent = read('recent'), mode = 'ref', data, loading, guide, timer, busy = false;
    let entries = [], messages = [], lessons = [], headings = [], hits = [], selected, active = 0;
    const byKey = new Map(), byType = new Map(), drafts = new Map(), outputs = new Map(), history = [];
    const button = (text, fn, cls = 'ghost-btn small') => {
      const b = el('button', cls, text);
      b.type = 'button';
      b.onclick = fn;
      return b;
    };
    const action = async fn => {
      try { await fn(); } catch (err) { toast(errText(err), true); }
    };
    function example(id, code, startEditing = false) {
      const wrap = el('div', 'ref-ex');
      const pre = el('pre', 'ref-code'), ta = el('textarea', 'ref-edit hidden');
      ta.value = drafts.get(id) ?? code;
      ta.setAttribute('aria-label', 'Edit Lua example');
      ta.spellcheck = false;
      ta.rows = Math.max(4, Math.min(20, ta.value.split('\n').length + 1));
      const paint = () => { pre.innerHTML = window.highlightLua(ta.value); };
      paint();
      const out = el('pre', 'doc-output');
      out.setAttribute('role', 'status');
      out.hidden = true;
      const show = (text, error = false) => {
        outputs.set(id, [text, error]);
        const target = ref.querySelector('.doc-output');
        const box = selected?.key === id && target ? target : out;
        box.hidden = false;
        box.classList.toggle('doc-error', error);
        box.textContent = text;
      };
      if (outputs.has(id)) show(...outputs.get(id));
      const edit = button('Edit', () => {
        const editing = !ta.classList.toggle('hidden');
        pre.classList.toggle('hidden', editing);
        edit.textContent = editing ? 'Done' : 'Edit';
        if (editing) ta.focus(); else paint();
      });
      edit.classList.add('doc-edit-toggle');
      const run = button('Execute', async () => {
        if (busy) return toast('An example is still collecting output.', true);
        if (!ta.value.trim()) return show('Enter Lua code first.', true);
        const snapshot = game();
        if ((mode === 'ref' || mode === 'recipes') && selected?.key === id) remember(selected);
        busy = true;
        run.disabled = true;
        show('Waiting for console output…');
        try { await execute(api.bridge, snapshot, ta.value, show); }
        catch (err) { show(errText(err), true); }
        finally { busy = false; run.disabled = false; }
      }, 'primary-btn small');
      run.prepend(icon('play'));
      run.title = 'Execute in the selected game(s) · Ctrl+Enter';
      const copy = button('Copy', () => action(async () => { await api.copy(ta.value); toast('Example copied'); }));
      copy.prepend(icon('copy'));
      const reset = button('Restore', () => {
        ta.value = code;
        drafts.delete(id);
        outputs.delete(id);
        out.hidden = true;
        reset.disabled = true;
        paint();
      });
      reset.title = 'Restore the original example';
      reset.disabled = ta.value === code;
      ta.oninput = () => { drafts.set(id, ta.value); reset.disabled = ta.value === code; };
      ta.onkeydown = e => {
        if (e.key === 'Enter' && (e.ctrlKey || e.metaKey)) { e.preventDefault(); run.click(); }
        if (e.key === 'Escape') { e.preventDefault(); e.stopPropagation(); edit.click(); edit.focus(); }
      };
      const bar = el('div', 'ref-actions');
      bar.append(run, edit, copy, reset);
      wrap.append(pre, ta, bar, out, el('small', 'doc-note', 'Shared console · first 2 seconds of output. Later messages appear in Console.'));
      if (startEditing) edit.click();
      return wrap;
    }
    const typeOf = entry => entry?.type?.replace(/\?|\[\]/g, '');
    function related(entry) {
      const links = new Map();
      const add = name => {
        const short = name.replace(/^Services\./, '');
        const hit = byKey.get(name) || byKey.get(short) || byKey.get(entry.group + '.' + name) || byKey.get('Services.' + short);
        if (hit && hit !== entry) links.set(hit.key, hit);
      };
      if (entry.parentKey) {
        add(entry.parentKey);
        const members = byKey.get(entry.parentKey).children;
        for (const other of members) if (other.example === entry.example) add(other.key);
        for (const other of members) {
          if ((entry.type && other.name.startsWith(entry.type + ':')) ||
              (other.type && entry.name.startsWith(other.type + ':'))) add(other.key);
        }
      }
      if (entry.group === 'Model' || entry.type === 'Model') {
        add('Model:AttachTo'); add('Enum.BodyPart'); add('ModelService.Load');
      }
      if (entry.key === 'Services.PacketService.Create') {
        add('PacketService.Resend'); add('PacketService.GetFieldTypes'); add('Packet:Cancel');
      }
      const text = [entry.type, entry.desc, entry.example, entry.sig].filter(Boolean).join(' ');
      if (entry.kind === 'event') { add('Signal:Connect'); add('Connection:Disconnect'); }
      const aliases = new Map();
      for (const [, local, service, fn] of text.matchAll(/\blocal\s+(\w+)\s*=\s*Services\.(\w+)(?:\.(\w+))?/g)) {
        const owner = fn ? typeOf(byKey.get(service + '.' + fn)) : service;
        if (owner) aliases.set(local, owner);
      }
      for (const match of text.matchAll(/\b(?:Services\.)?([A-Za-z_]\w*)([.:]\w+(?:\.\w+)*)?/g)) {
        const name = aliases.get(match[1]) || match[1];
        const full = name + (match[2] || '');
        if (name === 'Enum') add(full.split('.').slice(0, 2).join('.'));
        else if (match[2]) add(full);
      }
      if (entry.key.startsWith('Services.PacketService.')) {
        add('Enum.Packet'); add('Enum.PacketDirection');
      }
      if (entry.kind === 'enum') {
        for (const other of entries) if (other !== entry && other.hay.includes(entry.key.toLowerCase() + '.')) add(other.key);
      }
      // A type can have dozens of members. Prefer exact references above, then constructors and siblings.
      if (entry.kind !== 'library') {
        const result = byType.get(typeOf(entry));
        for (const other of result?.members.slice(0, 5) || []) add(other.key);
        const own = byType.get(entry.group);
        for (const other of own?.sources.slice(0, 3) || []) add(other.key);
      }
      const nav = el('div', 'doc-related');
      for (const hit of [...links.values()].slice(0, 9)) {
        const label = hit.parentKey ? hit.name : hit.key.replace(/^Services\./, '');
        nav.append(button(label, () => go(hit), 'doc-link'));
      }
      return nav;
    }
    function enumPicker(entry) {
      const area = el('div', 'doc-enum');
      const filter = el('input', 'ref-edit');
      filter.type = 'search';
      filter.placeholder = 'Filter ' + entry.members.length + ' members';
      filter.setAttribute('aria-label', filter.placeholder);
      const matches = el('div', 'doc-related');
      const redraw = () => {
        const q = clean(filter.value);
        const exact = entry.members.filter(m => !q || m.id.includes(q) || clean(m.value || '').includes(q));
        const hits = exact.length ? exact : entry.members.filter(m => near(q, m.id));
        matches.replaceChildren();
        const add = start => {
          for (const m of hits.slice(start, start + 24)) {
            const path = entry.key + '.' + m.label;
            const label = m.value && m.value !== m.label ? m.label + ' = ' + m.value : m.label;
            const b = button(label, () => action(async () => { await api.copy(path); toast(path + ' copied'); }), 'doc-link');
            b.title = 'Copy ' + path;
            matches.append(b);
          }
          if (start + 24 < hits.length) {
            const more = button('More (' + (hits.length - start - 24) + ')', () => { more.remove(); add(start + 24); });
            matches.append(more);
          }
        };
        if (hits.length) add(0);
        else matches.textContent = 'No matching members';
      };
      const query = input.value.trim().split(/\s+/).pop().split('.').pop();
      const id = clean(query);
      if (id && id !== entry.short && entry.members.some(m => m.id.includes(id) || near(id, m.id))) filter.value = query;
      filter.oninput = redraw;
      redraw();
      area.append(filter, matches);
      return area;
    }
    function remember(entry) {
      recent = [entry.key, ...recent.filter(k => k !== entry.key)].slice(0, 40);
      persist('recent', recent);
    }
    function tableDetails(title, fields, owner, depth = 0) {
      const details = el('details', 'doc-fields');
      details.append(el('summary', null, title));
      for (const [field, type] of Object.entries(fields)) {
        const name = type.replace(/[?\[\]]/g, '').replace(/^table<string, (\w+)>$/, '$1');
        const help = data.recordHelp?.[owner]?.[field];
        if (owner && depth < 4 && data.records?.[name]) {
          const nested = tableDetails(field + ' · ' + type, data.records[name], name, depth + 1);
          if (help) nested.firstChild.after(el('p', 'ref-desc', help));
          details.append(nested);
        } else {
          const line = el('div', 'ref-desc');
          line.append(el('code', null, field), '  ' + type + (help ? ' · ' + help : ''));
          details.append(line);
        }
      }
      return details;
    }
    function guideLink(card, title, label = title) {
      // The guide is rendered lazily on the first visit.
      if (!data.guide.includes('## ' + title + '\n')) return;
      card.append(button(label, () => {
        saveLocation();
        switchMode('guide');
        const section = headings.find(h => h.title === title);
        if (section) open(section, false);
      }, 'doc-link'));
    }
    function detail(entry, explicit = true) {
      selected = entry;
      if (mode === 'guide') {
        if (explicit) entry.heading.scrollIntoView({ block: 'start' });
        return;
      }
      ref.replaceChildren();
      ref.scrollTop = 0;
      if (!entry) {
        const empty = el('div', 'ref-empty', 'No results. Try “packet”, “button” or “position”.');
        empty.append(button('Reset filters', () => switchMode('ref')));
        ref.append(empty);
        return;
      }
      if (mode === 'learn') {
        const i = lessons.indexOf(entry);
        const nav = el('div', 'docs-bar');
        const prev = button('Previous', () => open(lessons[i - 1]));
        const next = button(i + 1 === lessons.length ? 'Reference' : 'Next step', () => {
          if (i + 1 === lessons.length) { saveLocation(); switchMode('ref'); } else open(lessons[i + 1]);
        });
        prev.disabled = i === 0;
        nav.append(prev, el('span', 'ref-kind', 'Step ' + (i + 1) + ' / ' + lessons.length), next);
        ref.append(nav, el('h2', null, entry.title), el('p', 'ref-desc', entry.text), el('p', 'doc-tip', entry.result),
          example(entry.key, entry.example));
        if (entry.task && entry.answer) {
          const solution = el('details', 'doc-solution');
          solution.append(el('summary', null, 'Show solution'));
          solution.ontoggle = () => {
            if (!solution.open || solution.childElementCount > 1) return;
            const solved = entry.example.replace(entry.original, () => entry.answer);
            const change = el('p', 'ref-desc');
            change.append('Replace ', el('code', null, entry.original), ' with ', el('code', null, entry.answer), '.');
            solution.append(change, example(entry.key + '-solution', solved));
          };
          ref.append(el('h3', null, 'Try it'), el('p', 'ref-desc', entry.task), solution);
        }
        ref.append(related(entry));
        return;
      }
      if (explicit) remember(entry);
      const top = el('div', 'docs-bar');
      top.append(el('strong', null, entry.group));
      const fav = button('', () => {
        if (favorites.has(entry.key)) favorites.delete(entry.key); else favorites.add(entry.key);
        persist('favorites', [...favorites]);
        if (collection.value === 'favorites') render(); else paintFavorite();
      });
      function paintFavorite() {
        const on = favorites.has(entry.key);
        fav.textContent = on ? '★ Saved' : '☆ Favorite';
        fav.setAttribute('aria-pressed', String(on));
      }
      paintFavorite();
      top.append(fav);
      const card = el('section', 'ref-card');
      const head = el('div', 'ref-head');
      const sig = el('code', 'ref-sig');
      sig.innerHTML = window.highlightLua(entry.sig).trimEnd();
      head.append(sig, el('span', 'ref-badge ' + entry.kind, entry.kind === 'fn' ? 'function' : entry.kind));
      if (entry.type) head.append(el('span', 'ref-kind', entry.type));
      card.append(head);
      if (entry.kind === 'error') {
        for (const [heading, text] of [['What happened', entry.cause], ['How to fix it', entry.fix]]) {
          const line = el('p', 'ref-desc');
          for (const [i, part] of text.split('`').entries()) line.append(i % 2 ? el('code', null, part) : part);
          card.append(el('h3', null, heading), line);
        }
        guideLink(card, 'Common errors', 'All messages and fixes');
        guideLink(card, 'What happens after Execute?');
      } else if (entry.desc) card.append(el('p', 'ref-desc', entry.desc));
      const packetEntry = /^Recipes\.(?:Packet|Global\.hookfunction)/.test(entry.key) ||
        ['Packet', 'PacketHook', 'PacketService'].includes(entry.group) || entry.name === 'hookfunction';
      if (packetEntry || /Set(?:Fly|Speed|NoFall)/.test(entry.name)) {
        card.append(el('p', 'doc-warning', 'Flying, disabling fall damage, changing speed and sending custom packets break the rules of many servers. Use singleplayer or obtain permission.'));
      }
      if (packetEntry) guideLink(card, 'How the server sees it');
      if (entry.group === 'Packet') guideLink(card, 'Cancel a packet', 'Cancel and delay packets');
      const types = new Set(entry.payloadTypes || [entry.changeType || entry.type]);
      for (const raw of types) {
        const type = (raw || '').split(',')[0].replace(/[?\[\]]/g, '');
        if (!data.records?.[type]) continue;
        const label = entry.changeType ? 'Before and after' : entry.payloadTypes ? 'Callback' : 'Fields';
        card.append(tableDetails(label + ' · ' + raw.split(',')[0], data.records[type], type));
      }
      if (data.optionTables?.[entry.optionsType]) card.append(tableDetails('Options', data.optionTables[entry.optionsType]));
      if (entry.members) card.append(enumPicker(entry));
      if (entry.children?.length) {
        const summary = el('div', 'doc-functions');
        for (const item of entry.children) {
          const link = button(item.sig, () => go(item), 'doc-link');
          link.append(el('span', null, item.desc));
          summary.append(link);
        }
        card.append(el('h3', null, 'Functions and methods'), summary);
      }
      if (entry.example) card.append(example(entry.key, entry.example));
      card.append(related(entry));
      ref.append(top, card);
      if (entry.about) ref.append(el('p', 'ref-about', entry.about));
    }
    let shown = 0, renderedQuery = '', saveOnSearch = false;
    function appendRows(end) {
      const fragment = document.createDocumentFragment();
      const q = input.value.trim();
      let last = hits[shown - 1]?.group;
      for (let i = shown; i < Math.min(end, hits.length); i++) {
        const hit = hits[i];
        if (mode === 'ref' && !q && collection.value !== 'recent' && hit.group !== last) {
          last = hit.group;
          fragment.append(el('li', 'h1', last));
        }
        const li = el('li', 'doc-result');
        const label = hit.title || (q || collection.value === 'recent' ? hit.key.replace(/^Services\./, '') : hit.name);
        const b = button(label, () => open(hit), 'doc-item');
        b.tabIndex = -1;
        b.title = hit.sig || label;
        b.dataset.index = i;
        li.append(b);
        fragment.append(li);
      }
      list.append(fragment);
      shown = Math.min(end, hits.length);
    }
    list.onscroll = () => {
      if (shown < hits.length && list.scrollTop + list.clientHeight >= list.scrollHeight - 80) appendRows(shown + 60);
    };
    function mark() {
      const old = list.querySelector('[aria-current=true]');
      if (old) { old.removeAttribute('aria-current'); old.tabIndex = -1; }
      if (active >= shown) appendRows(active + 1);
      const next = list.querySelector('[data-index="' + active + '"]');
      if (next) { next.setAttribute('aria-current', 'true'); next.tabIndex = 0; }
    }
    function open(entry, rememberLocation = true) {
      if (!entry) return;
      if (rememberLocation && entry !== selected && (selected || mode === 'guide')) saveLocation();
      const i = hits.indexOf(entry);
      if (i < 0) { input.value = ''; render(entry); return; }
      active = i;
      saveOnSearch = true;
      mark();
      if (entry === selected && mode !== 'guide') {
        if (mode === 'ref' || mode === 'recipes') remember(entry);
      } else detail(entry);
      list.querySelector('[aria-current=true]')?.scrollIntoView({ block: 'nearest' });
    }
    function saveLocation() {
      if (!data) return;
      const editState = [...ref.querySelectorAll('textarea')].map(e => e.classList.contains('hidden') ? null
        : [e.selectionStart, e.selectionEnd, e.scrollTop]);
      history.push({ mode, query: renderedQuery, kind: kind.value, list: collection.value, selected,
        shown, listTop: list.scrollTop, top: mode === 'guide' ? body.scrollTop : ref.scrollTop,
        editState,
        solution: ref.querySelector('.doc-solution')?.open });
      if (history.length > 30) history.shift();
      $('docBack').hidden = false;
    }
    function go(entry) {
      saveLocation();
      // A link near the end of the catalog must not allocate every preceding row.
      switchMode('ref', entry, { query: entry.key });
      ref.focus({ preventScroll: true });
    }
    function render(preferred) {
      clearTimeout(timer);
      timer = 0;
      if (!data) return;
      const q = input.value.trim();
      let pool = mode === 'guide' ? headings : mode === 'learn' ? lessons : entries;
      if (mode === 'errors') pool = messages;
      if (mode === 'recipes') pool = entries.filter(entry => entry.kind === 'recipe');
      if (mode === 'ref') {
        if (collection.value === 'recent') pool = recent.map(k => byKey.get(k)).filter(Boolean);
        if (collection.value === 'favorites') pool = pool.filter(e => favorites.has(e.key));
        if (collection.value === 'examples') pool = pool.filter(e => e.example);
        if (kind.value) pool = pool.filter(e => e.kind === kind.value);
      }
      renderedQuery = input.value;
      saveOnSearch = Boolean(preferred);
      if (mode === 'guide' && q.length >= 10) {
        const pasted = fold(q).replace(/\s+/g, ' ');
        if (messages.some(e => pasted.includes(e.message))) pool = headings.filter(h => h.title === 'Common errors');
        else pool = search(pool, q);
        hits = pool;
      } else hits = search(pool, q, messages);
      active = Math.max(0, hits.indexOf(preferred));
      list.replaceChildren();
      shown = 0;
      appendRows(Math.max(60, active + 1));
      $('docCount').textContent = hits.length + (hits.length === 1 ? ' result' : ' results') + '  ·  ↑ ↓  Enter';
      if (mode === 'guide' && !hits.length) $('docCount').textContent = 'No matching sections';
      mark();
      if (mode !== 'guide') detail(hits[active], Boolean(preferred));
      else if (preferred) detail(preferred);
      else selected = null;
      if (preferred) list.querySelector('[aria-current=true]')?.scrollIntoView({ block: 'nearest' });
      else list.scrollTop = 0;
      $('docBack').hidden = !history.length;
    }
    function switchMode(next, preferred, state) {
      mode = next;
      input.value = state?.query || '';
      kind.value = state?.kind || '';
      collection.value = state?.list || '';
      $('docFilters').hidden = mode !== 'ref';
      input.placeholder = mode === 'errors' ? 'Paste an error message…' : 'Name or task (EN / PL)…';
      for (const b of document.querySelectorAll('.doc-mode')) {
        b.classList.toggle('active', b.dataset.mode === mode);
        b.setAttribute('aria-pressed', String(b.dataset.mode === mode));
      }
      ref.classList.toggle('hidden', mode === 'guide');
      body.classList.toggle('hidden', mode !== 'guide');
      $('docHint').textContent = mode === 'learn' ? 'Execute each step separately. Use Clear between experiments.'
        : mode === 'errors' ? 'Paste a message from F9, including the file and line number.'
        : mode === 'recipes' ? 'Each recipe runs on its own. Review the code and use Clear between recipes.'
        : mode === 'guide' ? 'Search sections or edit a Lua example. Copy for AI copies the full handbook.' : 'Ctrl+F to search · Alt+← to go back';
      if (mode === 'guide' && !guide) {
        guide = window.renderMarkdown(data.guide);
        body.innerHTML = guide.html;
        headings = guide.toc.map(h => {
          const heading = body.querySelector('[id="' + h.id + '"]');
          let text = '';
          for (let n = heading.nextElementSibling; n && !/^H\d$/.test(n.tagName); n = n.nextElementSibling) text += ' ' + n.textContent;
          return index({ key: h.text, title: h.text, name: h.text, desc: text, group: 'Guide', heading });
        });
        for (const [i, pre] of body.querySelectorAll('pre[data-lua]').entries()) {
          const code = pre.textContent;
          const copy = button('Copy Lua', () => action(async () => { await api.copy(code); toast('Example copied'); }));
          const edit = button('Edit example', () => {
            const panel = example('guide-' + i, code, true);
            pre.replaceWith(panel);
            copy.remove();
            edit.remove();
            panel.querySelector('textarea').focus();
          });
          pre.after(copy, edit);
        }
      }
      render(preferred);
    }
    function bind() {
      for (const b of document.querySelectorAll('.doc-mode')) b.onclick = () => {
        if (b.dataset.mode !== mode) saveLocation();
        switchMode(b.dataset.mode);
      };
      kind.onchange = collection.onchange = () => render();
      input.oninput = () => {
        // Keep the last opened page once, without recording each intermediate keystroke.
        if (saveOnSearch && input.value !== renderedQuery) {
          saveLocation();
          saveOnSearch = false;
        }
        clearTimeout(timer);
        timer = setTimeout(() => render(), 70);
      };
      $('docBack').onclick = () => {
        const last = history.pop();
        if (!last) return;
        switchMode(last.mode, last.selected, last);
        if (last.shown > shown) appendRows(last.shown);
        if (mode !== 'guide') {
          const solution = ref.querySelector('.doc-solution');
          if (last.solution && solution) { solution.open = true; solution.ontoggle(); }
          for (const [i, editor] of ref.querySelectorAll('textarea').entries()) {
            const edit = last.editState[i];
            if (!edit) continue;
            editor.closest('.ref-ex').querySelector('.doc-edit-toggle').click();
            editor.setSelectionRange(edit[0], edit[1]);
            editor.scrollTop = edit[2];
          }
          ref.scrollTop = last.top;
        } else body.scrollTop = last.top;
        list.scrollTop = last.listTop;
      };
      body.onclick = e => {
        const link = e.target.closest('a[data-anchor]');
        if (!link) return;
        e.preventDefault();
        const heading = headings.find(h => h.heading.id === link.dataset.anchor);
        if (heading) { saveLocation(); open(heading, false); }
      };
      document.addEventListener('keydown', e => {
        if (!isActive() || document.querySelector('dialog[open], .modal:not([hidden])')) return;
        if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 'f') {
          e.preventDefault(); input.focus(); input.select(); return;
        }
        if (e.altKey && e.key === 'ArrowLeft' && history.length) { e.preventDefault(); $('docBack').click(); return; }
        if (e.target !== input && !list.contains(e.target)) return;
        if (e.key === 'Escape') { e.preventDefault(); input.value = ''; render(); input.focus(); return; }
        if (!['ArrowDown', 'ArrowUp', 'Enter'].includes(e.key)) return;
        e.preventDefault();
        if (timer) { clearTimeout(timer); timer = 0; render(); }
        if (!hits.length) return;
        if (e.key === 'Enter') { open(hits[active]); if (mode !== 'guide') ref.focus(); return; }
        active = Math.max(0, Math.min(hits.length - 1, active + (e.key === 'ArrowUp' ? -1 : 1)));
        mark();
        const b = list.querySelector('[aria-current=true]');
        if (e.target !== input) b.focus();
        b.scrollIntoView({ block: 'nearest' });
      });
      $('docOpen').onclick = () => action(() => api.docs.open());
      $('docCopy').onclick = () => action(async () => {
        const doc = await api.docs.get().catch(() => '');
        const text = doc?.trim() ? doc : data.guide;
        if (!text) throw new Error('Documentation is missing. Rebuild the docs first.');
        await api.copy(text);
        toast(text === data.guide ? 'Reference unavailable. Copied the guide only.' : 'Reference copied to the clipboard');
      });
      $('docClear').onclick = () => action(async () => {
        const g = game();
        const games = await targets(api.bridge, g);
        for (const target of games) {
          const result = await api.bridge.reset(g.id, target.pid, 'console');
          if (result?.ok === false) throw new Error(result.error || 'The game rejected Clear.');
        }
        toast('Stopped the example');
      });
    }
    return function loadDocs() {
      if (loading) return loading;
      loading = api.docs.api().then(async model => {
        data = { ...model, guide: model.guideMarkdown || await api.docs.get() };
        entries = catalog(data);
        messages = entries.filter(entry => entry.kind === 'error');
        for (const group of data.classes) byType.set(group.name, { members: [], sources: [] });
        for (const entry of entries) {
          byKey.set(entry.key, entry);
          byKey.set(entry.key.replace(/^Services\./, ''), entry);
          byType.get(entry.group)?.members.push(entry);
          if (entry.kind === 'fn') byType.get(typeOf(entry))?.sources.push(entry);
        }
        lessons = (data.lessons || []).map((item, i) => index({ ...item, key: 'lesson-' + i, name: item.title,
          group: 'Learn', desc: [item.text, item.result, item.task].join(' ') }));
        bind();
        switchMode('ref');
      }).catch(err => {
        loading = null;
        ref.replaceChildren(el('p', 'doc-error', errText(err)), button('Retry', loadDocs));
      });
      return loading;
    };
  };
})();
