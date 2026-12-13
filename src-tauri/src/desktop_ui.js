function installOmnixDesktop(css, icons, makeViews, makeSettings, makeData, createApi, installAuth, font, platform, controlUrl, makeResume, appVersion) {
  'use strict';
  if (location.origin !== 'https://www.omni-x.co.in' || window !== window.top) return;
  const doc = document;
  const transport = createApi();
  const reads = new Map();
  const pages = new Map();
  const freshFor = 30_000;
  const retainFor = 180_000;
  const api = { ...transport, get: cachedGet };
  const v = makeViews(icons);
  const data = makeData(api, v);
  const markRead = data.createMarkRead(() => request(resource('mentions/read-all'), { method: 'PATCH' }));
  const settings = makeSettings(icons);
  const desktopRoutes = new Set(Object.keys(v.labels));
  const settingsTabs = { '': 'Personal info', workspace: 'Workspace', appearance: 'Appearance', themes: 'Themes', terms: 'Terms' };
  const periods = ['Last 7 days', 'Last 30 days', 'Last 90 days'];
  const themeKey = 'omnix.desktop.theme';
  const modes = { Auto: 'auto', 'Workspace context': 'workspace', 'Web research': 'web', Synthesis: 'hybrid' };
  const appearance = matchMedia('(prefers-color-scheme: dark)');
  const reduced = matchMedia('(prefers-reduced-motion: reduce)');
  const homeRoute = '/dashboard';
  const phone = platform === 'ios' || platform === 'android';
  const resume = phone ? makeResume?.(localStorage) : null;
  const updateKey = `omnix.appUpdate.available.${appVersion}`;
  const releaseVersion = /^\d+\.\d+\.\d+(?:\+[0-9A-Za-z.-]+)?$/;
  const savedUpdate = stored(updateKey);
  const durableRecords = new Set(['/decisions', '/tasks', '/initiatives', '/history']);
  const state = {
    path: homeRoute, route: homeRoute, phone, user: '', workspace: null, workspaces: [], profile: null,
    appUpdate: !phone && releaseVersion.test(savedUpdate) ? savedUpdate : '',
    appUpdateChannel: '', appUpdateNotes: '',
    recents: [], unread: 0, markReadPending: false, collapsed: false, channel: null, thread: null, messages: [],
    draft: '', attachments: [], streaming: false, busy: false, evidence: '', sourceTab: 'Evidence',
    board: false, query: '', tab: '', filter: '', sort: '', period: '', work: [], attention: [], inbox: [], channels: [],
  };
  const routeViews = new Map();
  const drafts = new Map();
  let host;
  let root;
  let canvas;
  let dialog;
  let feedback;
  let pageData;
  let dataError;
  let bootstrapError;
  let session;
  let profileRequest;
  let confirmedProfileUser;
  let booting = false;
  let loading = false;
  let pageRequest;
  let searchRequest;
  let searchTimer;
  let searchItems = [];
  let searchError = '';
  let searchPending = false;
  let sidebarRequest;
  let activeStream;
  let lastPrompt;
  let editName = false;
  let dialogOrigin;
  let dialogSubmit;
  let dialogRestoreFocus;
  let sourceOrigin;
  let toastTimer;
  let onlineSessionLostAt;
  let online = navigator.onLine;
  let warmTimer;
  let mobileDepth = 0;
  let stopWatchingSignIn;
  let cachedPage = false;
  let announcedUpdate = stored('omnix.appUpdate.announced');

  function cachedGet(url, { signal, workspace } = {}) {
    const account = transport.context();
    if (!account) return transport.get(url, { signal, workspace });
    if (signal?.aborted) return Promise.reject(signal.reason);
    const scope = workspace || '';
    const key = JSON.stringify([account.user, scope, url]);
    const current = reads.get(key);
    if (current?.pending) return current.pending;
    if (current && Date.now() - current.updated < freshFor) return Promise.resolve(current.value);

    const entry = { user: account.user, workspace: scope };
    const timeout = new AbortController();
    const timer = setTimeout(() => timeout.abort(), 20_000);
    // Page navigation cancels rendering, while the shared read can warm the next page.
    entry.pending = transport.get(url, { signal: timeout.signal, workspace }).then(value => {
      if (reads.get(key) === entry) {
        entry.value = value;
        entry.updated = Date.now();
      }
      return value;
    }).catch(error => {
      if (reads.get(key) === entry) reads.delete(key);
      throw error;
    }).finally(() => {
      clearTimeout(timer);
      entry.pending = null;
    });
    reads.set(key, entry);
    while (reads.size > 80) reads.delete(reads.keys().next().value);
    return entry.pending;
  }

  function clearWorkspaceReads(user = state.user, workspace = state.workspace?.id) {
    for (const [key, entry] of reads) {
      if (entry.user === user && (!entry.workspace || entry.workspace === workspace)) reads.delete(key);
    }
    for (const [key, entry] of pages) {
      if (entry.scope === `${user}:${workspace || ''}`) pages.delete(key);
    }
    if (user && workspace) resume?.write(user, workspace, { pages: {} });
  }

  function stored(key, fallback = '') {
    try { return localStorage.getItem(key) ?? fallback; } catch { return fallback; }
  }

  function store(key, value) {
    localStorage.setItem(key, value);
  }

  function asRoute(value) {
    try {
      const url = new URL(value, location.origin);
      if (url.origin !== location.origin) return '';
      if (url.pathname === '/files') url.pathname = '/sources';
      if (url.pathname === '/mentions') url.pathname = '/notifications';
      if (url.pathname.startsWith('/settings/')) {
        if (!url.searchParams.has('section')) url.searchParams.set('section', url.pathname.split('/')[2]);
        url.pathname = '/settings';
      }
      return desktopRoutes.has(url.pathname) ? url.pathname + url.search : '';
    } catch { return ''; }
  }

  async function request(url, options = {}) {
    const user = state.user;
    const scoped = { ...options, workspace: state.workspace?.id };
    if (!options.method && !options.raw) return api.get(url, scoped);
    const result = await transport.request(url, scoped);
    if (options.method && options.method !== 'GET') clearWorkspaceReads(user, scoped.workspace);
    return result;
  }

  function resource(name) {
    return data.scoped(state.workspace.id, name);
  }

  function scopeKey() {
    return `${state.user}:${state.workspace?.id || ''}`;
  }

  function routeKey(route) {
    return `${scopeKey()}:${route}`;
  }

  function applyTheme() {
    const theme = stored(themeKey, 'light');
    const resolved = theme === 'dark' || (theme === 'system' && appearance.matches) ? 'dark' : 'light';
    if (host.dataset.theme !== resolved) {
      host.dataset.theme = resolved;
      if (platform === 'android') window.omnixAndroidBars?.postMessage(resolved);
    }
    host.toggleAttribute('data-reduce', reduced.matches || stored('omnix.reduceMotion') === 'true');
    host.toggleAttribute('data-compact', stored('omnix.compactMode') === 'true');
  }

  function mount() {
    if (font && doc.fonts) {
      try {
        const bytes = Uint8Array.from(atob(font), char => char.charCodeAt(0));
        const face = new FontFace('Omnix Inter', bytes, { weight: '100 900' });
        doc.fonts.add(face);
        face.load().catch(() => {});
      } catch { /* The local system font follows the same layout. */ }
    }
    host = doc.createElement('div');
    host.id = 'omnix-desktop';
    if (phone) host.dataset.platform = platform;
    host.toggleAttribute('data-mac', navigator.platform.includes('Mac'));
    root = host.attachShadow({ mode: 'open' });
    const style = doc.createElement('style');
    style.textContent = css;
    canvas = doc.createElement('div');
    dialog = doc.createElement('dialog');
    feedback = doc.createElement('div');
    feedback.id = 'feedback';
    feedback.setAttribute('role', 'status');
    root.append(style, canvas, dialog, feedback);
    const boundary = doc.createElement('style');
    boundary.textContent = 'html:has(#omnix-desktop) > body > :not(#omnix-desktop,script,style) { display: none !important; }';
    host.append(boundary);
    doc.body.append(host);
    if (phone && window.visualViewport) {
      const viewport = window.visualViewport;
      function fitKeyboard() {
        const keyboard = viewport.scale === 1 && innerHeight - viewport.height > 100;
        host.toggleAttribute('data-keyboard', keyboard);
        host.style.setProperty('--phone-height', keyboard ? viewport.height + 'px' : '100dvh');
      }
      viewport.addEventListener('resize', fitKeyboard);
      fitKeyboard();
    }
    applyTheme();
    root.addEventListener('click', click);
    if (phone) {
      root.addEventListener('error', event => {
        if (event.target.matches('.phone-profile img')) event.target.hidden = true;
      }, true);
    } else {
      root.addEventListener('pointerover', warmDestination);
      root.addEventListener('focusin', warmDestination);
    }
    root.addEventListener('input', input);
    root.addEventListener('change', change);
    root.addEventListener('submit', submit);
    dialog.addEventListener('close', () => {
      canvas.removeAttribute('data-switching');
      dialogSubmit = null;
      const origin = !dialogOrigin?.isConnected && dialog.classList.contains('phone-mode-switcher')
        ? canvas.querySelector('[data-action="mobile-mode"]') : dialogOrigin;
      if (dialogRestoreFocus) dialogRestoreFocus();
      else origin?.focus({ preventScroll: true });
      dialogRestoreFocus = null;
      dialogOrigin = null;
      showPendingUpdate();
    });
    dialog.addEventListener('click', event => {
      if (event.target !== dialog) return;
      const box = dialog.getBoundingClientRect();
      if (event.clientX < box.left || event.clientX > box.right || event.clientY < box.top || event.clientY > box.bottom) dialog.close();
    });
  }

  let renderedPhoneRoute;
  const phoneScrollPositions = new Map();

  function render() {
    if (!canvas) return;
    const focused = root.activeElement;
    const inspectorAction = focused?.closest('.inspector') ? focused.dataset.action || '' : null;
    const focusedSource = focused?.dataset.sourceTrigger;
    const field = ['draft', 'search'].includes(focused?.id) ? focused.id : '';
    const selection = field ? [focused.selectionStart, focused.selectionEnd] : [];
    if (field === 'search') selection.push(focused.selectionDirection);
    const scrollTarget = phone ? '.phone-body, .viewport > .content' : '.viewport';
    const scroll = root.querySelector(scrollTarget)?.scrollTop || 0;
    const phoneRoute = phone ? routeKey(state.route) : null;
    if (phone && renderedPhoneRoute != null) {
      phoneScrollPositions.set(renderedPhoneRoute, scroll);
    }
    const transcript = root.querySelector('.transcript');
    const previousMessages = transcript?.scrollTop || 0;
    const atEnd = !transcript || transcript.scrollHeight - transcript.scrollTop - transcript.clientHeight < 60;
    const pageMarkup = page();
    const details = data.flags[state.path]?.resource && selectedRecord();
    canvas.innerHTML = v.shell({ ...state, details, offlineCache: !online && cachedPage }, pageMarkup);
    if (phone && state.path === '/settings') {
      canvas.querySelector('.tabs [aria-current="page"]')?.scrollIntoView({ block: 'nearest', inline: 'nearest' });
    }
    const viewport = root.querySelector(scrollTarget);
    if (viewport) viewport.scrollTop = phone ? phoneScrollPositions.get(phoneRoute) || 0 : scroll;
    if (phone) renderedPhoneRoute = phoneRoute;
    const nextTranscript = root.querySelector('.transcript');
    if (nextTranscript) nextTranscript.scrollTop = atEnd ? nextTranscript.scrollHeight : previousMessages;
    if (state.path === '/search') paintSearch();
    if (field) {
      const target = root.getElementById(field);
      target?.focus({ preventScroll: true });
      if (selection[0] !== null) target?.setSelectionRange(...selection);
    }
    if (inspectorAction !== null) {
      const inspector = canvas.querySelector('.inspector');
      const selector = inspectorAction ? `[data-action="${CSS.escape(inspectorAction)}"]` : 'a';
      (inspector?.querySelector(selector) || inspector?.querySelector('[data-action="evidence"]'))?.focus();
    }
    if (focusedSource && state.thread && !state.evidence) focusSourceTrigger(focusedSource);
    showPendingUpdate();
  }

  function showPendingUpdate() {
    if (phone || !state.appUpdate || state.appUpdate === announcedUpdate || booting || !session || dialog.open) return;
    announcedUpdate = state.appUpdate;
    try { store('omnix.appUpdate.announced', announcedUpdate); } catch { /* Suppress repeats for this session. */ }
    updateDialog();
  }

  function updateDialog() {
    if (platform === 'ios') {
      const testflight = state.appUpdateChannel === 'testflight';
      const destination = testflight ? 'TestFlight' : 'App Store';
      const notes = state.appUpdateNotes ? `<p class="update-notes">${v.escape(state.appUpdateNotes)}</p>` : '';
      const open = state.appUpdate ? v.button('Open ' + destination, 'app-update-download', 'ExternalLink', 'primary') : '';
      const automatic = v.button('Automatic update help', 'app-update-help', '', 'plain');
      showDialog(state.appUpdate ? `Omnix ${state.appUpdate} is available` : 'App updates',
        `${notes}<div class="dialog-actions">${automatic}${open}</div>`,
        { description: `Manage automatic downloads in ${destination} settings.` });
      return;
    }
    showDialog(`Omnix ${state.appUpdate} is available`,
      `<div class="dialog-actions">${v.button('Later', 'close', '', 'plain')}${v.button('View update', 'app-update-download', 'Download', 'primary')}</div>`,
      { description: 'Open the release page for installation options.', closeButton: false });
  }

  function syncAppUpdate() {
    const version = window.omnixAvailableUpdate;
    if (typeof version !== 'string' || (version ? !releaseVersion.test(version) : platform !== 'android')) return;
    if (state.appUpdate === version) return;
    state.appUpdate = version;
    if (platform === 'ios') {
      state.appUpdateChannel = window.omnixUpdateChannel === 'testflight' ? 'testflight' : 'app-store';
      state.appUpdateNotes = typeof window.omnixUpdateNotes === 'string' ? window.omnixUpdateNotes : '';
    }
    if (!phone) {
      try { store(updateKey, version); } catch { /* The update remains available for this session. */ }
    }
    render();
  }

  function pageState(icon, title, description, action = '') {
    return `<main class="content">${v.state(icon, title, description, action)}</main>`;
  }

  function page() {
    const localPage = phone && (cachedPage || state.path === '/more' || (state.workspace && state.path === '/chat' && !state.thread));
    if (!online && !localPage) return pageState('WifiOff', 'Can’t reach your workspace', 'Check your internet connection, then reload Omnix.', v.button('Reload workspace', 'reload', 'RefreshCw', 'primary'));
    if (bootstrapError) return pageState('CircleAlert', 'Couldn’t open your workspace', bootstrapError, v.button('Try again', 'bootstrap', 'RefreshCw', 'primary'));
    if (booting) return pageState('LoaderCircle', 'Opening workspace…', 'Loading your workspace and recent conversations.');
    if (state.path === '/workspace') return v.workspaces(state);
    if (state.path === '/settings') return settingsPage();
    if (phone && state.path === '/more') return v.more();
    if (!state.workspace) return pageState('FolderOpen', 'Set up a workspace', 'Create a workspace for your team, or check for invitations sent to the email address you signed in with.', v.tools(v.button('Create workspace', 'create-workspace', 'Plus', 'primary'), v.button('Join a workspace', 'invitations')));
    if (dataError) return pageState('CircleAlert', 'Couldn’t open ' + v.labels[state.path], dataError, v.button('Try again', 'reload-page', 'RefreshCw', 'primary'));
    if (loading && !['/dashboard', '/search', '/settings', '/more'].includes(state.path) && !(phone && state.path === '/chat' && !state.thread)) return pageState('LoaderCircle', 'Loading ' + v.labels[state.path].toLowerCase() + '…', '');
    if (state.path === '/dashboard') return v.home(state);
    if (state.path === '/chat') return state.thread ? v.thread(state) : v.newChat(state);
    if (state.path === '/conversations') return v.discussions(state);
    if (state.path === '/search') return v.search(state);
    if (state.path === '/notifications') return v.inbox(state);
    if (state.path === '/integrations') return v.integrations(state);
    if (state.path === '/analytics') return v.analytics(state);
    if (data.flags[state.path]) {
      const id = new URL(state.route, location.origin).searchParams.get('id');
      if (id && data.flags[state.path].resource) {
        const item = data.array(pageData).find(record => record.id === id);
        return item ? v.details(state, data.detail(state.path, { ...item, workspace_name: state.workspace.name })) : pageState('Search', 'Record unavailable', 'The record may have been moved or deleted.', v.go('Back to ' + v.labels[state.path], state.path));
      }
      return v.records(state, data.records(state.path, data.array(pageData), state));
    }
    return v.home(state);
  }

  function settingsPage() {
    const section = new URL(state.route, location.origin).searchParams.get('section') || '';
    const active = settingsTabs[section] || 'Personal info';
    const nav = Object.entries(settingsTabs).map(([key, label]) => v.go(label, '/settings' + (key ? '?section=' + key : ''), '', '', false, `aria-current="${active === label ? 'page' : 'false'}"`)).join('');
    const user = state.profile || {};
    const model = {
      name: user.display_name || user.username || 'Omnix user', handle: user.username ? '@' + user.username : '—',
      email: user.email ? user.email[0] + '••••@••••' : '—', photo: v.profilePhoto(user.avatar_url),
      editing: editName, compact: stored('omnix.compactMode') === 'true', reduce: stored('omnix.reduceMotion') === 'true',
      theme: ({ system: 'System', light: 'Light', dark: 'Dark' })[stored(themeKey, 'light')] || 'Light',
    };
    return `<main class="content settings">${v.heading('Settings', 'Your profile and preferences for this app.')}<nav class="tabs" aria-label="Settings sections">${nav}</nav>${settings.panel({ section: active, data: model, workspace: state.workspace || { name: 'No workspace selected' } })}</main>`;
  }

  function saveRoute() {
    routeViews.set(routeKey(state.path), { tab: state.tab, filter: state.filter, sort: state.sort, period: state.period, board: state.board, query: state.query });
    drafts.set(routeKey(state.route), state.draft);
  }

  function saveDraft(text, route = state.route, user = state.user, workspace = state.workspace?.id) {
    if (!resume || !user || !workspace) return;
    drafts.set(`${user}:${workspace}:${route}`, text);
    resume.saveDraft(user, workspace, route, text);
  }

  function navigate(next, { replace = false, focus = false, preserve = true } = {}) {
    const route = asRoute(next);
    if (!route) return;
    if (dialog?.open) dialog.close();
    if (preserve) saveRoute();
    if (!preserve || route !== state.route) {
      const stream = activeStream;
      activeStream = null;
      lastPrompt = null;
      stream?.abort();
    }
    if (location.pathname + location.search !== route) {
      const method = replace ? 'replaceState' : 'pushState';
      if (phone && !replace) mobileDepth += 1;
      history[method]({ ...history.state, omnixDesktop: true, omnixMobileDepth: mobileDepth }, '', route);
    }
    const path = route.split('?')[0];
    const previous = routeViews.get(routeKey(path));
    Object.assign(state, { route, path, tab: '', filter: '', sort: '', period: path === '/analytics' ? 'Last 30 days' : '', board: false, query: '' }, previous);
    state.draft = drafts.get(routeKey(route)) ?? resume?.draft(state.user, state.workspace?.id, route) ?? '';
    if (phone && !state.draft && new URL(route, location.origin).searchParams.get('starter') === 'release') state.draft = 'Summarize release readiness.';
    state.attachments = [];
    state.thread = null;
    state.channel = null;
    state.messages = [];
    state.evidence = '';
    sourceOrigin = null;
    state.chatError = '';
    state.streaming = false;
    state.busy = false;
    state.focusSearch = focus;
    editName = false;
    loadPage();
    if (focus && path === '/search') root.getElementById('search')?.focus();
  }

  function flatten(workspaces, organization = '', parentId = null) {
    return data.array(workspaces).flatMap(item => [
      { ...item, parent_workspace_id: item.parent_workspace_id || parentId, organization: item.organization_name || organization },
      ...flatten(item.subspaces, organization || item.name, item.id),
    ]);
  }

  async function bootstrap(context) {
    if (booting) return;
    session = context;
    state.user = context.user;
    confirmedProfileUser = null;
    state.profile = context.profile ? { ...context.profile, avatar_url: null } : null;
    booting = true;
    bootstrapError = '';
    const saved = resume?.read(context.user).workspace;
    const restored = resume?.fresh(saved) && saved.item.id === context.workspace;
    if (restored) {
      state.workspace = saved.item;
      state.workspaces = [saved.item];
      booting = false;
      navigate(state.route, { replace: true, preserve: false });
    }
    render();
    profileRequest = api.get('/profile').then(profile => {
      if (api.context()?.user !== context.user || session !== context) return;
      const resolved = Object.fromEntries(Object.entries(profile || {}).filter(([, value]) => value != null));
      state.profile = { ...context.profile, ...resolved, avatar_url: profile?.avatar_url ?? null };
      confirmedProfileUser = context.user;
      render();
    }).catch(() => {});
    try {
      const workspaces = await api.get('/workspaces/hierarchy');
      if (api.context()?.user !== context.user) return;
      state.workspaces = flatten(workspaces);
      state.workspace = state.workspaces.find(workspace => workspace.id === context.workspace) || state.workspaces[0] || null;
      if (saved && saved.item.id !== state.workspace?.id) {
        clearWorkspaceReads(context.user, saved.item.id);
        state.work = [];
        state.attention = [];
        state.recents = [];
        cachedPage = false;
      }
      if (state.workspace) setWorkspace(state.workspace.id);
      else resume?.write(context.user, '', { workspace: null });
    } catch (error) {
      if ([401, 403].includes(error?.status)) {
        resume?.clear(context.user);
        state.workspace = null;
        cachedPage = false;
      }
      if (!state.workspace) bootstrapError = errorMessage(error);
    } finally {
      booting = false;
      render();
    }
    if (bootstrapError || api.context()?.user !== context.user) return;
    if (!restored || state.workspace?.id !== saved.item.id) navigate(state.route, { replace: true, preserve: false });
    openPendingShortcut();
    refreshSidebar();
  }

  function setWorkspace(id) {
    store('omnix.activeWorkspaceId.' + state.user, id);
    store('omnix.activeWorkspaceId', id);
    if (state.workspace?.id === id) {
      const { id, name, organization, parent_workspace_id } = state.workspace;
      resume?.write(state.user, '', { workspace: { item: { id, name, organization, parent_workspace_id }, updated: Date.now() } });
    }
  }

  function switchWorkspace(id) {
    const selected = state.workspaces.find(workspace => workspace.id === id);
    if (!selected) return;
    saveRoute();
    activeStream?.abort();
    sidebarRequest?.abort();
    state.workspace = selected;
    state.recents = [];
    state.unread = 0;
    state.work = [];
    state.attention = [];
    setWorkspace(id);
    navigate(homeRoute, { preserve: false });
    refreshSidebar();
  }

  function warmDestination(event) {
    const target = event.target.closest?.('[data-action^="nav:"]');
    if (!target || target.contains(event.relatedTarget)) return;
    const workspace = state.workspace?.id;
    if (!workspace || !online) return;
    const path = asRoute(target.dataset.action.slice(4)).split('?')[0];
    if (!data.flags[path] && path !== '/conversations') return;
    clearTimeout(warmTimer);
    warmTimer = setTimeout(() => {
      if (state.workspace?.id !== workspace || !target.isConnected || state.path === path) return;
      const read = path === '/conversations'
        ? api.get(data.scoped(workspace, 'channels'), { workspace })
        : data.list(path, workspace);
      read.catch(() => {});
    }, 100);
  }

  async function refreshSidebar() {
    if (!state.workspace) return;
    sidebarRequest?.abort();
    const pending = new AbortController();
    sidebarRequest = pending;
    const workspace = state.workspace.id;
    const results = await Promise.allSettled([
      data.list('/history', workspace, pending.signal),
      request(resource('mentions/unread-count'), { signal: pending.signal }),
    ]);
    if (pending.signal.aborted || state.workspace?.id !== workspace) return;
    if (results[0].status === 'fulfilled') state.recents = results[0].value.filter(item => !item.is_archived).slice(0, 4);
    if (results[1].status === 'fulfilled') state.unread = results[1].value.unread_count || 0;
    render();
  }

  function errorMessage(error) {
    if (error?.status === 401) return 'Your session expired. Sign in again to continue.';
    if ([403, 404].includes(error?.status)) return 'This item is unavailable in the current workspace.';
    return 'Check your connection and try again.';
  }

  async function loadPage(refresh = false) {
    pageRequest?.abort();
    searchRequest?.abort();
    clearTimeout(searchTimer);
    const pending = new AbortController();
    pageRequest = pending;
    const { path, workspace } = state;
    const currentRoute = state.route;
    const currentUser = state.user;
    const scope = scopeKey();
    const pageRoute = data.flags[path] ? path : currentRoute;
    const key = routeKey(pageRoute);
    const localPage = workspace && resume?.read(currentUser, workspace.id).pages?.[pageRoute];
    const remembered = resume?.fresh(localPage) ? localPage : null;
    const recent = pages.get(key);
    const cached = recent && Date.now() - recent.updated < retainFor ? recent : remembered;
    const visible = !!cached;
    cachedPage = visible;
    const valid = () => !pending.signal.aborted && pageRequest === pending && api.context()?.user === currentUser;
    const params = new URL(currentRoute, location.origin).searchParams;
    const get = url => api.get(url, { workspace: workspace?.id, signal: pending.signal });
    dataError = '';
    pageData = visible ? structuredClone(cached.data) : null;
    loading = !visible && !!workspace && !['/workspace', '/settings', '/search'].includes(path);
    if (visible) {
      Object.assign(state, structuredClone(cached.view));
      if (path === '/notifications') inboxData();
      if (path === '/analytics') analyticsData();
    }
    if (path === '/chat' && params.has('conversation')) {
      state.thread ||= state.recents.find(item => item.id === params.get('conversation')) || { id: params.get('conversation'), title: 'Conversation' };
    }
    render();
    if (!workspace || (!online && phone) || (!refresh && recent && Date.now() - recent.updated < freshFor)) return;
    try {
      if (data.flags[path]) {
        const list = await data.list(path, workspace.id, pending.signal);
        if (valid()) pageData = path === '/tasks' ? list.map(item => ({ ...item, priority: item.priority || stored('omnix.desktop.priority.' + scopeKey() + '.' + item.id) })) : list;
      } else if (path === '/dashboard') {
        const items = pageData || [[], [], [], []];
        const results = await Promise.allSettled([data.list('/history', workspace.id, pending.signal), data.list('/decisions', workspace.id, pending.signal), data.list('/tasks', workspace.id, pending.signal), get(data.scoped(workspace.id, 'mentions'))].map(async (read, index) => {
          const result = await read;
          if (!valid()) return;
          items[index] = data.array(result);
          if (!visible) {
            homeData(items);
            render();
          }
        }));
        if (valid()) {
          if (results.every(result => result.status === 'rejected')) throw results[0].reason;
          if (visible && results.some(result => result.status === 'rejected')) return;
          pageData = items;
          homeData(items);
        }
      } else if (path === '/conversations') {
        const channels = data.array(await get(data.scoped(workspace.id, 'channels'))).filter(item => !item.is_archived);
        const channel = channels.find(item => item.id === params.get('id')) || (!phone && !params.has('id') ? channels[0] : null);
        const messages = channel ? await get(data.scoped(workspace.id, `channels/${encodeURIComponent(channel.id)}/messages`)) : [];
        if (valid()) {
          pageData = channels;
          Object.assign(state, { channels, channel, messages: data.array(messages) });
        }
      } else if (path === '/chat' && state.thread) {
        const id = encodeURIComponent(state.thread.id);
        const [thread, messages] = await Promise.all([get('/conversations/' + id), get('/conversations/' + id + '/messages')]);
        if (valid()) Object.assign(state, { thread, messages: data.array(messages) });
      } else if (path === '/notifications') {
        const results = await Promise.all([get(data.scoped(workspace.id, 'mentions')), get(data.scoped(workspace.id, 'activity')), get('/workspace-invites')]);
        if (valid()) {
          pageData = results.map(data.array);
          inboxData();
        }
      } else if (path === '/search') {
        resetSearch();
      } else if (path === '/analytics') {
        const results = await Promise.all(['/history', '/decisions', '/tasks'].map(route => data.list(route, workspace.id, pending.signal)));
        if (valid()) {
          pageData = results;
          analyticsData();
        }
      } else if (path === '/integrations') {
        const connection = await get(data.integration(workspace.id, 'connection'));
        if (valid()) state.github = connection && { ...connection, connected: true };
      }
      if (valid() && (data.flags[path] || ['/dashboard', '/conversations', '/notifications', '/analytics', '/integrations'].includes(path) || (path === '/chat' && state.thread))) {
        const fields = {
          '/dashboard': ['work', 'attention'], '/chat': ['thread', 'messages'],
          '/conversations': ['channels', 'channel', 'messages'], '/integrations': ['github'],
        }[path] || [];
        const view = Object.fromEntries(fields.map(field => [field, state[field]]));
        const entry = { scope, updated: Date.now(), data: structuredClone(pageData), view: structuredClone(view) };
        pages.set(key, entry);
        if (resume && (path === '/dashboard' || path === '/chat' || durableRecords.has(path))) {
          resume.savePage(currentUser, workspace.id, pageRoute, { ...entry, data: path === '/dashboard' ? null : entry.data });
        }
        cachedPage = true;
        while (pages.size > 36) pages.delete(pages.keys().next().value);
      }
    } catch (error) {
      if (valid()) {
        if (!visible || [401, 403, 404].includes(error?.status)) {
          pages.delete(key);
          cachedPage = false;
          if ([401, 403, 404].includes(error?.status)) {
            clearWorkspaceReads(currentUser, workspace.id);
            pageData = null;
          }
          dataError = errorMessage(error);
        }
      }
    } finally {
      if (valid()) {
        loading = false;
        render();
      }
    }
  }

  function homeData([chats, decisions, tasks, mentions]) {
    const recent = (items, path, label, icon) => items.map(item => {
      const row = data.viewRow(path, item, state);
      return { title: row.title, subtitle: label + ' · ' + v.date(item.updated_at || item.created_at), route: row.route, icon, updated: item.updated_at || item.created_at || '' };
    });
    state.work = [...recent(chats.filter(item => !item.is_archived), '/history', 'AI chat', 'MessagesSquare'), ...recent(decisions, '/decisions', 'Decision', 'BookOpen'), ...recent(tasks, '/tasks', 'Task', 'ListTodo')].sort((a, b) => b.updated.localeCompare(a.updated)).slice(0, 3);
    const assigned = tasks.filter(task => task.owner_user_id === state.user && task.due_date && task.status !== 'complete').sort((a, b) => a.due_date.localeCompare(b.due_date));
    const unread = mentions.filter(item => !item.read_at).flatMap(item => {
      const route = asRoute(item.source_url);
      return route ? [{ title: item.source_title, subtitle: 'Mention · ' + v.date(item.created_at), route, icon: 'Inbox' }] : [];
    });
    state.attention = [...recent(assigned, '/tasks', 'Task', 'ListTodo'), ...unread].slice(0, 3);
  }

  function inboxData() {
    const [mentions, activity, invites] = pageData || [[], [], []];
    const unread = mentions.filter(entry => !entry.read_at);
    state.unread = unread.length;
    const mentionItems = (state.tab === 'Unread' ? unread : mentions).map(item => ({ title: item.source_title, subtitle: item.source_preview || item.mentioned_by_name, updated: item.created_at, unread: !item.read_at, action: 'mention:' + item.id }));
    const activityItems = state.tab && state.tab !== 'All activity' ? [] : activity.map(item => ({ title: item.summary, subtitle: item.actor_name, updated: item.created_at, action: 'nav:' + data.activityTarget(item.event_type || '') }));
    const invitationItems = state.tab === 'Mentions' ? [] : invites.filter(item => item.status === 'pending').map(item => ({ title: `Join ${item.workspace_name || 'workspace'}`, subtitle: item.inviter_name, updated: item.created_at, unread: true, action: 'invitation:' + (item.invite_id || item.id) }));
    state.inbox = [...mentionItems, ...activityItems, ...invitationItems].sort((a, b) => (b.updated || '').localeCompare(a.updated || ''));
  }

  function analyticsData() {
    const [chats, decisions, tasks] = pageData || [[], [], []];
    const days = Number.parseInt(state.period.match(/\d+/)?.[0] || '30', 10);
    const now = Date.now();
    const interval = days * 86400000 / 4;
    const start = now - interval * 4;
    const completed = tasks.filter(task => task.status === 'complete' && Date.parse(task.completed_at || task.updated_at) >= start);
    state.stats = { conversations: chats.filter(item => Date.parse(item.created_at) >= start).length, decisions: decisions.filter(item => Date.parse(item.created_at) >= start).length, tasks: completed.length };
    state.weeks = Array.from({ length: 4 }, (_, i) => {
      const from = start + interval * i;
      const until = from + interval;
      return { label: v.date(new Date(until).toISOString()), total: completed.filter(task => { const at = Date.parse(task.completed_at || task.updated_at); return at >= from && at < until; }).length };
    });
  }

  function paintSearch() {
    const target = root.getElementById('search-results');
    if (!target) return;
    const type = ({ Discussions: 'Discussion', Decisions: 'Decision', Tasks: 'Task', Sources: 'Source' })[state.tab];
    const days = Number.parseInt(state.period.match(/\d+/)?.[0] || '0', 10);
    const from = Date.now() - days * 86400000;
    const visible = searchItems.filter(item => (!type || item.label === type) && (!state.filter || item.label === state.filter) && (!days || Date.parse(item.updated_at || item.created_at) >= from));
    target.innerHTML = v.searchResults(state, visible, searchPending, searchError);
  }

  function resetSearch() {
    searchRequest?.abort();
    clearTimeout(searchTimer);
    searchItems = [];
    searchError = '';
    const query = state.query.trim();
    searchPending = !!query;
    paintSearch();
    if (!query) return;
    const workspace = state.workspace.id;
    const pending = new AbortController();
    searchRequest = pending;
    searchTimer = setTimeout(async () => {
      try {
        const items = await data.search(workspace, query, pending.signal);
        if (!pending.signal.aborted) searchItems = items;
      } catch (error) {
        if (!pending.signal.aborted) searchError = errorMessage(error);
      } finally {
        if (!pending.signal.aborted) {
          searchPending = false;
          paintSearch();
        }
      }
    }, 200);
  }

  function showMessage(text) {
    feedback.textContent = text;
    clearTimeout(toastTimer);
    toastTimer = setTimeout(() => { feedback.textContent = ''; }, 4200);
  }

  function showDialog(title, body, { anchor, submit, description = '', closeButton = true, restoreFocus } = {}) {
    dialogOrigin = root.activeElement;
    dialogSubmit = submit;
    dialogRestoreFocus = restoreFocus;
    dialog.className = anchor ? 'anchored' : '';
    if (anchor) {
      const box = anchor.getBoundingClientRect();
      dialog.style.setProperty('--origin-x', Math.max(12, Math.min(box.left, innerWidth - 334)) + 'px');
      dialog.style.setProperty('--origin-y', Math.max(12, Math.min(box.bottom + 6, innerHeight - 290)) + 'px');
    }
    dialog.setAttribute('aria-labelledby', 'dialog-title');
    dialog.innerHTML = `<div class="heading"><div><h2 id="dialog-title">${v.escape(title)}</h2>${description ? `<p>${v.escape(description)}</p>` : ''}</div>${closeButton ? v.button('Close', 'close', 'X', 'plain', true) : ''}</div>${body}`;
    if (!dialog.open) dialog.showModal();
  }

  function choices(title, options, prefix, anchor) {
    showDialog(title, `<div class="menu-list">${options.map(value => v.button(value, prefix + value, '', 'plain')).join('')}</div>`, { anchor });
  }

  function closeDialog() {
    if (dialog.open) dialog.close();
  }

  function focusSourceTrigger(origin) {
    const triggers = canvas.querySelectorAll('[data-source-trigger]');
    const trigger = Array.from(triggers).find(button => button.dataset.sourceTrigger === origin);
    (trigger || canvas.querySelector('[data-source-trigger="toolbar"]') || root.getElementById('draft'))?.focus();
  }

  function closeSourceInspector() {
    const origin = sourceOrigin;
    sourceOrigin = null;
    state.evidence = '';
    render();
    focusSourceTrigger(origin);
  }

  function switcher(anchor) {
    function workspaceButton(item) {
      const selected = item.id === state.workspace?.id;
      const words = item.name.trim().split(/\s+/);
      const initials = (words.length === 1 ? words[0].slice(0, 2) : words.slice(0, 2).map(word => word[0]).join('')).toUpperCase();
      return `<button type="button" data-action="workspace:${v.escape(item.id)}" class="${selected ? 'selected' : 'plain'}" ${selected ? 'aria-current="true"' : ''}><span class="avatar" aria-hidden="true">${v.escape(initials)}</span><strong class="grow">${v.escape(item.name)}</strong>${selected ? v.icon('Check') : ''}</button>`;
    }
    const items = phone ? mobileWorkspaceTree(workspaceButton) : state.workspaces.map(workspaceButton).join('');
    showDialog('Switch workspace', `<div class="menu-list">${items}</div><footer>${v.go('Manage workspaces', '/workspace', 'Settings', 'plain')}</footer>`, { anchor: phone ? undefined : anchor });
    dialog.classList.add(phone ? 'phone-workspace-switcher' : 'workspace-switcher');
    if (!phone) canvas.setAttribute('data-switching', '');
  }

  function mobileWorkspaceTree(workspaceButton) {
    const workspaceIds = new Set(state.workspaces.map(item => item.id));
    const roots = state.workspaces.filter(item => !workspaceIds.has(item.parent_workspace_id));
    return roots.map((item, index) => {
      const children = state.workspaces.filter(child => child.parent_workspace_id === item.id);
      const group = `workspace-children-${index}`;
      const expand = children.length ? v.button(`Subspaces in ${item.name}`, 'workspace-expand', 'ChevronDown', 'plain', true,
        `aria-expanded="false" aria-controls="${group}"`) : '';
      return `<div><div class="workspace-option">${workspaceButton(item)}${expand}</div>${children.length ? `<div class="workspace-children" id="${group}" hidden>${children.map(workspaceButton).join('')}</div>` : ''}</div>`;
    }).join('');
  }

  function quickSwitcher() {
    showDialog('Quick switcher', '<input id="palette-query" class="palette-query" aria-label="Jump to a page or search" placeholder="Jump to a page or search…" type="search"><div class="menu-list" id="palette-items"></div>');
    dialog.classList.add('palette');
    paletteItems('');
    root.getElementById('palette-query')?.focus();
  }

  function paletteItems(query) {
    const items = [['New chat', '/chat', 'SquarePen'], ['Search', '/search', 'Search'], ['Workspaces', '/workspace', 'Folder'], ['Decisions', '/decisions', 'BookOpen'], ['Settings', '/settings', 'Settings'], ...v.groups.flatMap(([, options]) => options).filter(([label]) => !['New chat', 'Search', 'Decisions'].includes(label))];
    const found = items.filter(([label]) => label.toLowerCase().includes(query.toLowerCase()));
    root.getElementById('palette-items').innerHTML = found.length ? found.map(([label, route, graphic], i) => v.go(label, route, graphic, i ? 'plain' : 'selected')).join('') : v.button('Search for ' + query, 'search-query', 'Search', 'selected');
  }

  function field(label, key, { type = 'text', value = '', required, max = 180, options } = {}) {
    const attrs = `name="${v.escape(key)}" ${required ? 'required' : ''}`;
    const input = options ? `<select ${attrs}>${options.map(([name, key]) => `<option value="${v.escape(key)}" ${key === value ? 'selected' : ''}>${v.escape(name)}</option>`).join('')}</select>` : type === 'textarea' ? `<textarea ${attrs} maxlength="${max}">${v.escape(value)}</textarea>` : `<input ${attrs} type="${type}" value="${type === 'file' ? '' : v.escape(value)}" maxlength="${max}">`;
    return `<label class="field">${v.escape(label)}${input}</label>`;
  }

  function form(title, description, fields, action, handler) {
    showDialog(title, `<form id="dialog-form" class="stack">${fields}<p class="notice error" id="form-error" role="alert" hidden></p><div class="dialog-actions">${v.button('Cancel', 'close', '', 'plain')}<button type="submit" class="primary">${v.escape(action)}</button></div></form>`, { description, submit: handler });
  }

  function selectedRecord() {
    const id = new URL(state.route, location.origin).searchParams.get('id');
    return data.array(pageData).find(item => item.id === id);
  }

  async function recordForm(path, existing = null, lane = '') {
    if (path === '/history') { navigate('/chat'); return; }
    if (path === '/workspace') {
      form('Create workspace', 'Set up a workspace for your team.', field('Workspace name', 'name', { required: true, max: 100 }) + field('Description', 'description', { type: 'textarea', max: 4000 }), 'Create workspace', async values => {
        const created = await request('/workspaces', { method: 'POST', body: { name: values.get('name').trim(), description: values.get('description').trim() || null } });
        state.workspaces.push(created);
        switchWorkspace(created.id);
      });
      return;
    }
    if (path === '/sources') {
      form('Add source', 'Upload a file so Omnix can use it as context.', field('File', 'file', { type: 'file', required: true }), 'Upload', async values => {
        await upload(values.get('file'));
        loadPage();
      });
      return;
    }
    if (path === '/team') {
      form('Invite a member', `Invite someone to ${state.workspace.name}.`, field('Email address', 'email', { type: 'email', required: true, max: 320 }) + field('Role', 'role', { value: 'member', options: [['Member', 'member'], ['Admin', 'admin']] }), 'Send invitation', async values => {
        await request(resource('invites'), { method: 'POST', body: { email: values.get('email'), role: values.get('role') } });
        state.tab = 'Invitations';
        loadPage();
      });
      return;
    }
    if (path === '/conversations') {
      form('New discussion', 'Start a conversation with your workspace.', field('Title', 'name', { required: true, max: 80 }) + field('Message', 'content', { type: 'textarea', required: true, max: 6000 }), 'Post discussion', async values => {
        const channel = await request(resource('channels'), { method: 'POST', body: { name: values.get('name').trim() } });
        try {
          await request(resource(`channels/${encodeURIComponent(channel.id)}/messages`), { method: 'POST', body: { content: values.get('content').trim(), client_nonce: crypto.randomUUID() } });
        } catch (error) {
          const route = data.route('/conversations', channel.id);
          drafts.set(routeKey(route), values.get('content'));
          navigate(route);
          showMessage('The discussion was created. The first message is saved as a draft.');
          return;
        }
        navigate(data.route('/conversations', channel.id));
      });
      return;
    }
    const model = data.flags[path];
    if (!model?.resource) return;
    if (path === '/decisions' && existing) {
      form('Edit decision', '', field('Status', 'status', { value: existing.status, options: Object.entries(model.statusChoices) }), 'Save changes', async values => {
        await request(resource('decisions/' + encodeURIComponent(existing.id) + '/status'), { method: 'PATCH', body: { status: values.get('status') } });
        loadPage();
      });
      return;
    }
    const name = { '/tasks': 'Task', '/decisions': 'Title', '/initiatives': 'Initiative' }[path];
    const description = { '/tasks': `Add an action item to ${state.workspace.name}.`, '/decisions': 'Record the decision and why the team chose it.', '/initiatives': 'Group work around a shared outcome.' }[path];
    let fields = field(name, 'title', { required: true, value: existing?.title });
    if (path === '/decisions') {
      fields += field('Decision', 'description', { type: 'textarea', max: 4000 }) + field('Rationale', 'decision_reason', { type: 'textarea', max: 6000 });
    } else {
      const scope = scopeKey();
      const members = await request(resource('members')).catch(() => []);
      if (scope !== scopeKey() || path !== state.path) return;
      const options = [['Unassigned', ''], ...data.array(members).map(item => [item.full_name || item.email || 'Workspace member', item.user_id])];
      fields += field(path === '/tasks' ? 'Assignee' : 'Owner', 'owner_user_id', { value: existing?.owner_user_id || '', options });
      if (path === '/tasks') {
        fields += field('Due date', 'due_date', { type: 'date', value: existing?.due_date || '' });
        fields += field('Priority', 'priority', { value: existing?.priority || 'Medium', options: ['Medium', 'High', 'Low'].map(priority => [priority, priority]) });
        fields += field('Status', 'status', { value: data.taskStatus[lane] || (existing?.status === 'idea' ? 'planned' : existing?.status) || 'planned', options: Object.entries(model.statusChoices) });
      }
      if (path === '/initiatives' || existing) fields += field('Description', 'description', { type: 'textarea', value: existing?.description || '', max: 4000 });
    }
    const nonce = crypto.randomUUID();
    const title = existing ? 'Edit ' + model.action.slice(4) : model.action;
    form(title, description, fields, existing ? 'Save changes' : model.action.replace('New', 'Create'), async values => {
      const body = Object.fromEntries(Array.from(values, ([key, value]) => [key, String(value).trim() || null]));
      const priority = body.priority;
      delete body.priority;
      if (!existing) body.client_nonce = nonce;
      const saved = await request(resource(model.resource) + (existing ? '/' + encodeURIComponent(existing.id) : ''), { method: existing ? 'PATCH' : 'POST', body });
      if (priority && saved?.id) {
        try { store('omnix.desktop.priority.' + scopeKey() + '.' + saved.id, priority); } catch { /* Task changes are already saved. */ }
      }
      if (existing || path === '/decisions' || path === '/initiatives') navigate(data.route(path, saved.id));
      else loadPage();
    });
  }

  async function acceptInvite(id) {
    const items = await request('/workspace-invites');
    const item = data.array(items).find(candidate => (candidate.invite_id || candidate.id) === id);
    if (!item) { showMessage('This invitation is no longer available.'); return; }
    form('Join ' + (item.workspace_name || 'workspace'), `${item.inviter_name || 'A workspace member'} invited you to join.`, '', 'Accept invitation', async () => {
      const joined = await request(`/workspace-invites/${encodeURIComponent(id)}/accept`, { method: 'POST' });
      if (!state.workspaces.some(workspace => workspace.id === joined.id)) state.workspaces.push(joined);
      switchWorkspace(joined.id);
    });
  }

  async function invitationList(retry = false) {
    if (!retry) showDialog('Join a workspace', '<div id="workspace-invitations" tabindex="-1" aria-live="polite"></div>');
    const content = root.getElementById('workspace-invitations');
    const user = state.user;
    const isCurrent = () => dialog.open && content.isConnected && api.context()?.user === user;
    content.innerHTML = '<p>Checking for invitations…</p>';
    if (retry) content.focus();

    try {
      const items = data.array(await request('/workspace-invites')).filter(item => item.status === 'pending');
      if (!isCurrent()) return;
      const back = v.button('Back to workspace setup', 'close', '', 'plain');
      content.innerHTML = items.length
        ? `<div class="menu-list">${items.map(item => v.button(item.workspace_name || 'Workspace', 'invitation:' + (item.invite_id || item.id), 'Folder', 'plain')).join('')}</div>`
        : `<div class="stack"><p><strong>No pending invitations</strong></p><p>Ask a workspace admin to invite the email address you signed in with, then check here again.</p></div><div class="dialog-actions">${back}</div>`;
    } catch (error) {
      if (!isCurrent()) return;
      const message = error?.status === 401 ? errorMessage(error) : 'Check your connection and try again.';
      const tryAgain = v.button('Try again', 'invitations-retry', 'RefreshCw', 'primary');
      content.innerHTML = `<div class="notice error"><strong>Couldn’t load invitations</strong><p>${v.escape(message)}</p></div><div class="dialog-actions">${tryAgain}</div>`;
    }
    if (root.activeElement === content) content.querySelector('button')?.focus();
  }

  async function upload(file, conversation, signal) {
    const body = new FormData();
    body.append('file', file);
    if (conversation) body.append('conversation_id', conversation);
    return request('/upload', { method: 'POST', body, signal });
  }

  async function download(id) {
    const file = data.array(pageData).find(item => item.id === id);
    const response = await request('/files/' + encodeURIComponent(id) + '/download', { raw: true });
    const url = URL.createObjectURL(await response.blob());
    const anchor = doc.createElement('a');
    anchor.href = url;
    anchor.download = file?.file_name || 'Download';
    anchor.click();
    setTimeout(() => URL.revokeObjectURL(url), 30000);
  }

  async function updateProfile(body) {
    const user = state.user;
    const profile = await request('/profile', { method: 'PATCH', body });
    if (api.context()?.user !== user) return;
    state.profile = profile;
    confirmedProfileUser = user;
    editName = false;
    render();
  }

  async function savePhoto(file) {
    if (!file.type.startsWith('image/') || file.size > 4 * 1024 * 1024) { showMessage('Choose an image under 4 MB.'); return; }
    const uri = URL.createObjectURL(file);
    try {
      const image = new Image();
      image.src = uri;
      await image.decode();
      const scale = Math.min(1, 420 / Math.max(image.width, image.height));
      const picture = doc.createElement('canvas');
      picture.width = Math.max(1, Math.round(image.width * scale));
      picture.height = Math.max(1, Math.round(image.height * scale));
      picture.getContext('2d').drawImage(image, 0, 0, picture.width, picture.height);
      await updateProfile({ avatar_url: picture.toDataURL('image/jpeg', 0.76) });
    } finally { URL.revokeObjectURL(uri); }
  }

  async function sendReply() {
    if (!state.channel || state.busy || !state.draft.trim()) return;
    const conversation = state.channel.id;
    const scope = scopeKey();
    const content = state.draft.trim();
    const { route, user, workspace } = state;
    state.busy = true;
    render();
    try {
      const links = [];
      for (const attachment of state.attachments) {
        const file = await upload(attachment);
        if (file?.id) links.push({ resource_type: 'file', resource_id: file.id, label: file.file_name || attachment.name });
      }
      const message = await request(resource(`channels/${encodeURIComponent(conversation)}/messages`), { method: 'POST', body: { content, context_links: links, client_nonce: crypto.randomUUID() } });
      saveDraft('', route, user, workspace?.id);
      if (scope !== scopeKey() || conversation !== state.channel?.id) return;
      state.messages.push(message);
      state.draft = '';
      state.attachments = [];
    } finally {
      if (scope === scopeKey() && conversation === state.channel?.id) {
        state.busy = false;
        render();
      }
    }
  }

  async function readStream(response, controller, onEvent) {
    const reader = response.body?.getReader();
    if (!reader) throw new Error('No response stream');
    const decode = new TextDecoder();
    let buffer = '';
    let timer;
    function readLines(final = false) {
      const lines = buffer.split(/\r?\n/);
      buffer = final ? '' : lines.pop() || '';
      for (const line of lines) {
        if (line.startsWith('data:') && line.slice(5).trim() !== '[DONE]') onEvent(JSON.parse(line.slice(5)));
      }
    }
    try {
      for (;;) {
        timer = setTimeout(() => controller.abort(new Error('The response timed out.')), 45000);
        const { value, done } = await reader.read();
        clearTimeout(timer);
        if (done) break;
        buffer += decode.decode(value, { stream: true });
        readLines();
      }
      buffer += decode.decode();
      readLines(true);
    } finally {
      clearTimeout(timer);
      reader.releaseLock();
    }
  }

  async function sendChat(prompt = null) {
    if (state.streaming || state.busy || !state.workspace) return;
    const message = prompt?.message || state.draft.trim();
    if (!message) return;
    const files = prompt?.files || [...state.attachments];
    const sendScope = scopeKey();
    const controller = new AbortController();
    let startingConversation = state.thread?.id || '';
    const initialPath = state.path;
    const { route, user, workspace } = state;
    saveDraft(message, route, user, workspace.id);
    const assistant = { role: 'assistant', content: '', sources: [], created_at: new Date().toISOString() };
    let uploaded = prompt?.uploaded || [];
    activeStream = controller;
    state.streaming = true;
    state.chatError = '';
    state.draft = '';
    state.attachments = [];
    lastPrompt = { message, files, uploaded };
    const stillHere = () => activeStream === controller && sendScope === scopeKey() && (state.path === initialPath || state.path === '/chat');
    if (!prompt || !state.messages.length) state.messages.push({ role: 'user', content: message, created_at: new Date().toISOString() });
    state.messages.push(assistant);
    render();
    let terminal = false;
    let frame;
    try {
      if (!uploaded.length) {
        for (const file of files) {
          const saved = await upload(file, startingConversation, controller.signal);
          if (saved?.id) uploaded.push(saved.id);
        }
      }
      const response = await request('/chat/stream', { method: 'POST', body: { message, conversation_id: startingConversation || undefined, attachment_ids: uploaded, search_mode: modes[state.modeLabel || 'Auto'] }, raw: true, signal: controller.signal });
      await readStream(response, controller, event => {
        if (!stillHere() || controller.signal.aborted) return;
        if (event.type === 'init' || event.type === 'done') {
          if (event.conversation_id && !startingConversation) {
            startingConversation = event.conversation_id;
            const target = data.route('/chat', startingConversation, 'conversation');
            if (phone) mobileDepth += 1;
            history.pushState({ ...history.state, omnixDesktop: true, omnixMobileDepth: mobileDepth }, '', target);
            state.route = target;
            state.path = '/chat';
            state.thread = { id: startingConversation, title: message.slice(0, 80) };
          }
          if (event.type === 'done') {
            terminal = true;
            if (typeof event.content === 'string') assistant.content = event.content;
          }
          if (Array.isArray(event.sources)) assistant.sources = event.sources;
        }
        if (event.type === 'token') assistant.content += event.text || '';
        if (event.type === 'sources' && Array.isArray(event.sources)) assistant.sources = event.sources;
        if (event.type === 'error') throw new Error('The response was interrupted.');
        if (!frame) frame = requestAnimationFrame(() => {
          frame = null;
          if (stillHere()) render();
        });
      });
      if (!terminal) throw new Error('The response ended early.');
      saveDraft('', route, user, workspace.id);
      if (stillHere()) {
        clearWorkspaceReads();
        if (resume && state.thread) resume.savePage(user, workspace.id, state.route, {
          scope: sendScope, updated: Date.now(), data: null, view: { thread: state.thread, messages: state.messages },
        });
      }
      lastPrompt = null;
    } catch (error) {
      if (stillHere()) {
        if (!controller.signal.aborted || controller.signal.reason instanceof Error) state.chatError = 'Your message is saved. Try again when you’re back online.';
        if (!state.thread) {
          state.draft = message;
          state.attachments = files;
        }
        if (!assistant.content) state.messages = state.messages.filter(item => item !== assistant);
      }
    } finally {
      if (frame) cancelAnimationFrame(frame);
      if (stillHere()) {
        state.streaming = false;
        activeStream = null;
        render();
        refreshSidebar();
      }
    }
  }

  async function click(event) {
    const link = event.target.closest?.('a.settings-link');
    if (phone && link) {
      const path = new URL(link.href).pathname;
      if (['/settings', '/settings/workspace', '/settings/terms'].includes(path)) {
        event.preventDefault();
        location.assign('/.well-known/omnix-web' + path);
      }
      return;
    }
    const target = event.target.closest?.('button[data-action]');
    if (!target || target.disabled) return;
    const action = target.dataset.action;
    const split = action.indexOf(':');
    const name = split < 0 ? action : action.slice(0, split);
    const value = split < 0 ? '' : action.slice(split + 1);
    try {
      switch (name) {
        case 'nav': navigate(value, { focus: value === '/search' }); break;
        case 'mobile-back':
          if (mobileDepth > 0) history.back();
          else navigate(state.path === '/chat' ? homeRoute : '/more', { replace: true });
          break;
        case 'mobile-mode': {
          const showWebMode = () => {
            if (!target.isConnected || dialog.open) return;
            showDialog('Switch app mode', v.modeChoices(), { anchor: target });
            dialog.classList.add('phone-mode-switcher');
          };
          const nativeMode = platform === 'android' ? window.omnixAndroidMode : null;
          if (!nativeMode) {
            showWebMode();
            break;
          }
          const fallback = setTimeout(showWebMode, 350);
          nativeMode.onmessage = ({ data }) => {
            if (data !== 'shown' && data !== 'omux') return;
            clearTimeout(fallback);
            if (dialog.open && dialog.classList.contains('phone-mode-switcher')) closeDialog();
            if (data === 'omux') void openMobileControl();
          };
          nativeMode.postMessage('show');
          break;
        }
        case 'mobile-control':
          closeDialog();
          await openMobileControl();
          break;
        case 'mobile-control-inbox': await openMobileControl('/inbox'); break;
        case 'workspace': switchWorkspace(value); break;
        case 'workspace-expand': {
          const children = root.getElementById(target.getAttribute('aria-controls'));
          children.hidden = !children.hidden;
          target.setAttribute('aria-expanded', String(!children.hidden));
          if (!children.hidden) children.firstElementChild?.scrollIntoView({ block: 'nearest' });
          break;
        }
        case 'switch': switcher(target); break;
        case 'collapse': state.collapsed = !state.collapsed; render(); root.querySelector('[data-action="collapse"]')?.focus(); break;
        case 'close': closeDialog(); break;
        case 'app-update':
          if (platform === 'android') location.assign('/.well-known/omnix-update');
          else if (phone || state.appUpdate) updateDialog();
          break;
        case 'app-update-help':
          if (platform === 'ios') location.assign('/.well-known/omnix-update/help');
          break;
        case 'app-update-download':
          closeDialog();
          location.assign('/.well-known/omnix-update');
          break;
        case 'tab':
          if (state.path === '/chat') state.sourceTab = value;
          else state.tab = value;
          if (state.path === '/notifications') inboxData();
          if (state.path === '/conversations') {
            state.channels = data.array(pageData).filter(item => value !== 'Unread' || item.unread_count > 0 || (item.last_message_at && !item.last_read_at));
          }
          render();
          break;
        case 'layout': state.board = value === 'board'; render(); break;
        case 'filter': {
          if (phone && state.path === '/search') {
            form('Filter', '', field('Type', 'type', { value: state.filter, options: [['Any', ''], ...['AI chat', 'Discussion', 'Decision', 'Task', 'Source', 'Initiative'].map(value => [value, value])] }) + field('Time', 'time', { value: state.period, options: [['Any time', ''], ...periods.map(value => [value, value])] }), 'Apply', values => {
              state.filter = values.get('type'); state.period = values.get('time'); render();
            });
            break;
          }
          const entries = state.path === '/search' ? ['AI chat', 'Discussion', 'Decision', 'Task', 'Source', 'Initiative'] : [...new Set(data.records(state.path, data.array(pageData), { ...state, filter: '' }).rows.map(item => item.cells[data.flags[state.path].statusIndex ?? 0]))];
          choices('Filter', ['Any', ...entries], 'filter-value:', target);
          break;
        }
        case 'filter-value': state.filter = value === 'Any' ? '' : value; closeDialog(); render(); break;
        case 'clear-filter': state.filter = ''; state.period = ''; render(); break;
        case 'sort': choices('Sort', ['Default', 'Name A–Z', 'Status', 'Newest first'], 'sort-value:', target); break;
        case 'sort-value': state.sort = value === 'Default' ? '' : value; closeDialog(); render(); break;
        case 'period': choices('Time range', state.path === '/analytics' ? periods : ['Any time', ...periods], 'period-value:', target); break;
        case 'period-value': state.period = value === 'Any time' ? '' : value; closeDialog(); if (state.path === '/analytics') analyticsData(); render(); break;
        case 'create': await recordForm(state.path); break;
        case 'create-workspace': await recordForm('/workspace'); break;
        case 'edit': await recordForm(state.path, selectedRecord()); break;
        case 'lane': await recordForm('/tasks', null, value); break;
        case 'record-options': choices('Record options', ['Copy link'], 'record-action:', target); break;
        case 'record-action': await navigator.clipboard.writeText(location.href); closeDialog(); showMessage('Link copied.'); break;
        case 'change-status': choices('Change status', Object.keys(data.flags[state.path].statusChoices), 'set-status:', target); break;
        case 'set-status': {
          const item = selectedRecord();
          const status = data.flags[state.path].statusChoices[value];
          if (!item || !status) return;
          await request(resource(data.flags[state.path].resource) + '/' + encodeURIComponent(item.id) + (state.path === '/decisions' ? '/status' : ''), { method: 'PATCH', body: { status } });
          closeDialog(); loadPage();
          break;
        }
        case 'search-retry': resetSearch(); break;
        case 'search-query': {
          const query = root.getElementById('palette-query')?.value || '';
          navigate('/search', { focus: true });
          state.query = query;
          render(); resetSearch();
          break;
        }
        case 'evidence':
        case 'source': {
          const origin = target.dataset.sourceTrigger;
          if (phone) {
            const sources = state.messages.flatMap(message => message.sources || []);
            const [message, source] = value.split(':').map(Number);
            const selected = state.messages[message]?.sources?.[source] || sources.at(-1);
            const link = v.safeURL(selected?.url);
            const route = routeKey(state.route);
            showDialog('Sources', selected ? `<div class="card stack"><h3>${v.escape(selected.title || 'Source')}</h3><p>${v.escape(selected.excerpt || selected.snippet || selected.quote || selected.content || '')}</p>${link ? `<a href="${v.escape(link)}" target="_blank" rel="noopener">Open source</a>` : ''}</div>` : '<p>No sources for this conversation yet.</p>', {
              restoreFocus: () => { if (routeKey(state.route) === route) focusSourceTrigger(origin); },
            });
          } else if (name === 'evidence' && state.evidence) {
            closeSourceInspector();
          } else {
            if (origin) sourceOrigin = origin;
            state.evidence = name === 'source' ? value : 'latest';
            state.sourceTab = 'Evidence';
            render();
            if (origin) canvas.querySelector('.inspector [data-action="evidence"]')?.focus();
          }
          break;
        }
        case 'chat-options': choices('Conversation options', ['Copy link', 'Archive conversation'], 'chat-action:', target); break;
        case 'chat-action':
          if (value === 'Copy link') { await navigator.clipboard.writeText(location.href); closeDialog(); showMessage('Link copied.'); }
          else if (state.thread) {
            await request('/conversations/' + encodeURIComponent(state.thread.id), { method: 'PATCH', body: { is_archived: true } });
            navigate('/history'); refreshSidebar();
          }
          break;
        case 'context': choices('Context', ['Workspace context', 'Web research', 'Synthesis'], 'context-value:', target); break;
        case 'model': choices('Answer mode', Object.keys(modes), 'context-value:', target); break;
        case 'context-value': state.modeLabel = value; state.contextLabel = value === 'Auto' ? 'Workspace context' : value; closeDialog(); render(); break;
        case 'attach': root.getElementById('attach')?.click(); break;
        case 'detach': state.attachments.splice(Number(value), 1); render(); break;
        case 'starter': state.draft = 'Summarize release readiness.'; saveDraft(state.draft); render(); root.getElementById('draft')?.focus(); break;
        case 'stop': activeStream?.abort(); break;
        case 'chat-retry': await sendChat(lastPrompt); break;
        case 'mention': {
          const item = pageData?.[0]?.find(entry => entry.id === value);
          if (!item) return;
          if (!item.read_at) await request(resource(`mentions/${encodeURIComponent(value)}/read`), { method: 'PATCH' });
          const next = asRoute(item.source_url);
          if (next) navigate(next); else loadPage();
          refreshSidebar();
          break;
        }
        case 'mark-read': {
          if (state.markReadPending || markRead.pending) break;
          state.markReadPending = true;
          render();
          try {
            await markRead.run();
            await loadPage();
            await refreshSidebar();
          } finally {
            state.markReadPending = false;
            render();
          }
          break;
        }
        case 'invitations': await invitationList(); break;
        case 'invitations-retry': await invitationList(true); break;
        case 'invitation': await acceptInvite(value); break;
        case 'download': await download(value); break;
        case 'external': { const url = v.safeURL(value); if (url) window.open(url, '_blank', 'noopener'); break; }
        case 'github-open': window.open('https://github.com/issues', '_blank', 'noopener'); break;
        case 'github-connect': {
          const result = await request(data.integration(state.workspace.id, 'connect'));
          const target = v.safeURL(result.authorize_url);
          if (target && new URL(target).hostname === 'github.com') location.assign(target);
          break;
        }
        case 'github-sync': {
          const workspace = state.workspace.id;
          const repositories = await request(data.integration(workspace, 'repositories'));
          const options = data.array(repositories).map(repo => [repo.full_name, repo.full_name]);
          if (!options.length) { showMessage('No repositories are available to sync.'); break; }
          form('Retry sync', 'Choose a GitHub repository.', field('Repository', 'repository', { options, required: true }), 'Sync', async values => {
            await request(data.integration(workspace, 'sync') + '&repository=' + encodeURIComponent(values.get('repository')), { method: 'POST' });
            loadPage();
          });
          break;
        }
        case 'slack-connect': showMessage('Slack connection is unavailable for this workspace.'); break;
        case 'profile-edit': editName = true; render(); root.getElementById('native-display-name')?.focus(); break;
        case 'profile-cancel': editName = false; render(); break;
        case 'profile-copy': if (state.profile?.username) { await navigator.clipboard.writeText('@' + state.profile.username); showMessage('Username copied.'); } break;
        case 'profile-photo': root.getElementById('native-photo')?.click(); break;
        case 'profile-reset-photo': await updateProfile({ remove_avatar: true }); break;
        case 'reload-page': loadPage(); break;
        case 'bootstrap': if (api.context()) bootstrap(api.context()); break;
        case 'reload': location.reload(); break;
      }
    } catch (error) { showMessage(errorMessage(error)); }
  }

  function input(event) {
    const target = event.target;
    if (target.id === 'draft') {
      state.draft = target.value;
      saveDraft(state.draft);
      const send = target.form.querySelector('button[type="submit"]');
      if (send) send.disabled = !state.draft.trim() || state.busy;
    }
    if (target.id === 'search') { state.query = target.value; resetSearch(); }
    if (target.id === 'palette-query') paletteItems(target.value);
  }

  async function change(event) {
    const target = event.target;
    try {
      if (target.id === 'attach') {
        if (target.files[0] && state.attachments.length < 10) state.attachments.push(target.files[0]);
        render();
      }
      if (target.id === 'native-photo' && target.files[0]) await savePhoto(target.files[0]);
      if (target.dataset.nativePref) {
        const key = target.dataset.nativePref === 'compact' ? 'omnix.compactMode' : 'omnix.reduceMotion';
        store(key, String(target.checked)); applyTheme();
      }
      if (target.name === 'native-theme') { store(themeKey, target.value.toLowerCase()); applyTheme(); render(); }
    } catch (error) { showMessage(errorMessage(error)); }
  }

  async function submit(event) {
    event.preventDefault();
    const form = event.target;
    if (form.id === 'dialog-form' && dialogSubmit) {
      const handler = dialogSubmit;
      const submitter = form.querySelector('[type="submit"]');
      const error = form.querySelector('#form-error');
      if (submitter.disabled) return;
      submitter.disabled = true;
      error.hidden = true;
      try {
        await handler(new FormData(form));
        if (dialogSubmit === handler) closeDialog();
      } catch (failure) {
        error.textContent = errorMessage(failure);
        error.hidden = false;
        submitter.disabled = false;
      }
      return;
    }
    try {
      if (form.id === 'composer') {
        if (state.path === '/conversations') await sendReply();
        else await sendChat();
      }
      if (form.id === 'native-name') await updateProfile({ display_name: root.getElementById('native-display-name').value.trim() });
    } catch (error) { showMessage(errorMessage(error)); }
  }

  function keyboard(event) {
    if (!host) return;
    if (event.key === 'Escape' && !event.isComposing && state.evidence && !dialog.open) {
      event.preventDefault();
      closeSourceInspector();
      return;
    }
    const mod = event.metaKey || event.ctrlKey;
    if (mod && event.key.toLowerCase() === 'k') {
      event.preventDefault(); event.stopImmediatePropagation(); quickSwitcher(); return;
    }
    if (mod && event.key.toLowerCase() === 'n' && event.shiftKey) {
      event.preventDefault(); event.stopImmediatePropagation(); navigate('/chat'); return;
    }
    const active = root.activeElement;
    if (active?.id === 'draft' && event.key === 'Enter' && !event.shiftKey && !event.isComposing) {
      event.preventDefault();
      if (state.draft.trim() && !state.streaming && !state.busy) active.form.requestSubmit();
    }
    if (dialog.open && dialog.classList.contains('palette')) {
      const items = [...dialog.querySelectorAll('#palette-items button')];
      const index = items.findIndex(item => item.classList.contains('selected'));
      if (event.key === 'Enter' && active?.id === 'palette-query') { event.preventDefault(); items[index]?.click(); }
      if (['ArrowDown', 'ArrowUp'].includes(event.key) && items.length) {
        event.preventDefault();
        const next = (index + (event.key === 'ArrowDown' ? 1 : -1) + items.length) % items.length;
        for (const [index, button] of items.entries()) button.className = index === next ? 'selected' : 'plain';
        items[next].scrollIntoView({ block: 'nearest' });
      }
    }
  }

  function checkSession() {
    if (phone && location.pathname === '/login') {
      if (session && transport.sessionUser() !== session.user) resume?.clear(session.user);
      if (!doc.documentElement.hasAttribute('data-on-phone-auth')) installAuth();
      stopWatchingSignIn?.();
      return;
    }
    const context = api.context();
    if (!context) {
      if (host && session) {
        onlineSessionLostAt ??= Date.now();
        if (Date.now() - onlineSessionLostAt < 5500) return;
        if (transport.sessionUser() !== session.user) resume?.clear(session.user);
        pageRequest?.abort(); searchRequest?.abort(); sidebarRequest?.abort(); activeStream?.abort();
        location.replace('/login?redirect=%2Fdashboard');
      }
      return;
    }
    onlineSessionLostAt = undefined;
    stopWatchingSignIn?.();
    if (context.user !== session?.user && (desktopRoutes.has(location.pathname) || asRoute(location.href) || location.pathname === '/onboarding')) {
      if (!host) mount();
      if (session && session.user !== context.user) { resume?.clear(session.user); location.reload(); return; }
      const initial = asRoute(location.href) || homeRoute;
      state.route = initial;
      state.path = initial.split('?')[0];
      bootstrap(context);
    }
  }

  function openPendingShortcut() {
    if (!phone || !host || !state.workspace) return;
    const shortcut = sessionStorage.getItem('omnix.launchShortcut');
    if (shortcut !== 'chat' && shortcut !== 'search') return;
    sessionStorage.removeItem('omnix.launchShortcut');
    navigate('/' + shortcut, { focus: shortcut === 'search' });
  }

  async function openMobileControl(path = '') {
    if (!controlUrl) return;
    const user = state.user;
    if (user && confirmedProfileUser !== user && profileRequest) {
      await Promise.race([profileRequest, new Promise(resolve => setTimeout(resolve, 1200))]);
    }
    if (state.user === user) location.assign(controlUrl + path);
  }

  function registerShortcuts() {
    window.omnixControlProfile = user => {
      if (!state.profile || state.user !== user || confirmedProfileUser !== user) return null;
      return {
        name: state.profile.display_name || state.profile.username || '',
        photo: v.profilePhoto(state.profile.avatar_url),
      };
    };
    window.omnixOpenShortcut = shortcut => {
      if (shortcut === 'control' && controlUrl) {
        setTimeout(() => { void openMobileControl(); }, 0);
        return true;
      }
      if (shortcut !== 'chat' && shortcut !== 'search') return false;
      sessionStorage.setItem('omnix.launchShortcut', shortcut);
      openPendingShortcut();
      return true;
    };
  }

  function start() {
    if (phone && location.pathname === '/login') installAuth();
    if (phone) {
      const installed = Symbol.for('omnix.workspace.installed');
      if (doc[installed]) return;
      doc[installed] = true;
      registerShortcuts();
    } else if (location.pathname === '/login') installAuth();
    if (!asRoute(location.href) && location.pathname !== '/onboarding') return;
    if (phone) {
      const observer = new MutationObserver(() => {
        if (location.pathname === '/login') checkSession();
      });
      observer.observe(doc.body, { childList: true, subtree: true });
      stopWatchingSignIn = () => { observer.disconnect(); stopWatchingSignIn = undefined; };
    }
    checkSession();
    window.addEventListener('omnix-app-update', syncAppUpdate);
    syncAppUpdate();
    const watchdog = setInterval(checkSession, 1500);
    window.addEventListener('pagehide', () => clearInterval(watchdog), { once: true });
    window.addEventListener('popstate', () => {
      if (!host) return;
      if (phone) mobileDepth = history.state?.omnixMobileDepth || 0;
      navigate(location.href, { replace: true });
    });
    window.addEventListener('storage', checkSession);
    window.addEventListener('omnix-auth-change', checkSession);
    window.addEventListener('keydown', keyboard, true);
    window.addEventListener('offline', () => { online = false; render(); });
    window.addEventListener('online', () => {
      online = true;
      if (phone && session) bootstrap(api.context() || session);
      else loadPage();
    });
    if (resume) doc.addEventListener('visibilitychange', () => {
      if (!doc.hidden && host && api.context()?.user === state.user && !state.streaming && !state.busy) loadPage(true);
    });
    appearance.addEventListener('change', () => { if (host) applyTheme(); });
    reduced.addEventListener('change', () => { if (host) applyTheme(); });
  }

  if (doc.readyState === 'loading') doc.addEventListener('DOMContentLoaded', start, { once: true });
  else start();
}
