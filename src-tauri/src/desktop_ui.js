function installOmnixDesktop(css, icons, makeViews, makeSettings, makeData, createApi, installAuth, font, platform, controlUrl, makeResume, appVersion) {
  'use strict';
  if (location.origin !== 'https://www.omni-x.co.in' || window !== window.top) return;
  const doc = document;
  const transport = createApi();
  const reads = new Map();
  const pages = new Map();
  const freshFor = 30_000;
  const retainFor = 180_000;
  const readTimeout = 20_000;
  const startupTimeout = 8_000;
  const startupRetryDelay = 400;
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
  const githubTabs = { '/github/issues': 'Issues', '/github/pulls': 'Pull requests' };
  if (!phone) Object.keys(githubTabs).forEach(route => desktopRoutes.add(route));
  const workspaceUrl = phone ? '/workspaces' : '/workspaces/hierarchy';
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
  let retryOnReconnect = false;
  let session;
  let confirmedProfileUser;
  let workspaceRead;
  let workspaceError = '';
  let booting = false;
  let loading = false;
  let pageRequest;
  let searchRequest;
  let searchTimer;
  let searchItems = [];
  let searchCursor = null;
  let searchError = '';
  let searchPending = false;
  let sidebarRequest;
  let activeStream;
  let lastPrompt;
  let editName = false;
  let dialogOrigin;
  let dialogSubmit;
  let toastTimer;
  let onlineSessionLostAt;
  let online = navigator.onLine;
  let warmTimer;
  let mobileDepth = 0;
  let stopWatchingSignIn;
  let cachedPage = false;
  let announcedUpdate = stored('omnix.appUpdate.announced');
  let sparkUser;
  let sparkOpening = false;
  let sparkAvailable = false;
  let sparkRejectedToken;
  let sparkLock = Promise.resolve();

  function sparkContext(context = transport.context()) {
    return !phone && context && context.user === session?.user && context.token !== sparkRejectedToken
      && (asRoute(location.href) || location.pathname === '/onboarding') && context;
  }

  function lockSpark() {
    sparkUser = undefined;
    sparkLock = window.__TAURI_INTERNALS__.invoke('spark_lock').catch(() => {});
    return sparkLock;
  }

  function rejectSparkSession(error, account) {
    if (!phone && error?.status === 401 && account && transport.context()?.token === account.token) {
      sparkRejectedToken = account.token;
      if (sparkUser) lockSpark();
      render();
    }
  }

  async function openSpark() {
    if (phone || sparkOpening) return;
    const account = sparkContext();
    if (!account) { showMessage('Sign in again to open Spark.'); return; }
    sparkUser = account.user;
    sparkOpening = true;
    render();
    try {
      await sparkLock;
      const current = sparkContext();
      if (current?.user !== sparkUser || !sparkUser) return;
      await window.__TAURI_INTERNALS__.invoke('spark_open', { token: current.token, user: current.user });
    } catch (error) {
      if (sparkUser && sparkContext()) showMessage(typeof error === 'string' ? error : 'Couldn’t open Spark.');
    } finally {
      // A session change can arrive while the open invocation is still in flight.
      if (!sparkUser || sparkContext()?.user !== sparkUser) await lockSpark();
      sparkOpening = false;
      render();
    }
  }

  function transientRead(error) {
    return error instanceof TypeError || error?.name === 'AbortError' ||
      [408, 500, 502, 503, 504].includes(error?.status);
  }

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
    // Share the retry with the document-start prefetch. Give a stalled launch
    // a second chance within the normal read budget, using a fresh signal.
    const startup = !state.workspace && (url === workspaceUrl || url === '/profile');
    const read = async timeoutMs => {
      const controller = new AbortController();
      const timer = setTimeout(() => controller.abort(), timeoutMs);
      try {
        return await transport.get(url, { signal: controller.signal, workspace });
      } finally {
        clearTimeout(timer);
      }
    };
    entry.pending = read(startup ? startupTimeout : readTimeout).catch(async error => {
      if (!startup || !online || !transientRead(error)) throw error;
      await new Promise(resolve => setTimeout(resolve, startupRetryDelay));
      if (!online || reads.get(key) !== entry || transport.context()?.user !== account.user) throw error;
      return read(readTimeout - startupTimeout - startupRetryDelay);
    }).then(value => {
      if (reads.get(key) === entry) {
        entry.value = value;
        entry.updated = Date.now();
      }
      return value;
    }).catch(error => {
      if (reads.get(key) === entry) reads.delete(key);
      rejectSparkSession(error, account);
      throw error;
    }).finally(() => {
      entry.pending = null;
    });
    reads.set(key, entry);
    while (reads.size > 80) reads.delete(reads.keys().next().value);
    return entry.pending;
  }

  // Start reads during document parsing. Bootstrap still verifies the workspace
  // before consuming any page data. Only use this account's saved selection.
  function warmStartup() {
    if (!online || !asRoute(location.href) || (phone && doc[Symbol.for('omnix.workspace.installed')])) return;
    const account = api.context();
    if (!account) return;
    const { user, workspace } = account;
    api.get(workspaceUrl).catch(() => {});
    api.get('/profile').catch(() => {});
    if (!workspace || stored('omnix.activeWorkspaceId.' + user) !== workspace) return;
    const path = location.pathname;
    const warm = url => api.get(url, { workspace }).catch(() => {});
    if (data.flags[path]?.resource) {
      warm(data.scoped(workspace, data.flags[path].resource));
    } else if (path === '/analytics' || (!phone && path === '/dashboard')) {
      warm('/conversations');
      warm(data.scoped(workspace, 'decisions'));
      warm(data.scoped(workspace, 'tasks'));
      if (path === '/dashboard') warm(data.scoped(workspace, 'mentions'));
    }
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
      if (phone && url.pathname === '/discussions') url.pathname = '/conversations';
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
    const account = phone ? null : transport.context();
    const result = await transport.request(url, scoped).catch(error => {
      rejectSparkSession(error, account);
      throw error;
    });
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
    root.addEventListener('error', event => {
      if (event.target.matches?.('.mobile-photo img, .author-photo img')) event.target.remove();
    }, true);
    root.addEventListener('focusout', event => {
      if (picker?.input === event.target) closeMentions();
    });
    if (!phone) {
      root.addEventListener('pointerover', warmDestination);
      root.addEventListener('focusin', warmDestination);
    }
    root.addEventListener('input', input);
    root.addEventListener('change', change);
    root.addEventListener('submit', submit);
    dialog.addEventListener('close', () => {
      closeMentions();
      formMentions.clear();
      dialogSubmit = null;
      const origin = !dialogOrigin?.isConnected && dialog.classList.contains('workspace-drawer')
        ? canvas.querySelector('[data-action="drawer"]') : dialogOrigin;
      const trigger = dialog.classList.contains('workspace-switcher') ? canvas.querySelector('.workspaceButton') : origin;
      trigger?.focus({ preventScroll: true });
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
    const reopenMentions = picker?.input.id === 'draft';
    if (reopenMentions) closeMentions();
    const focused = root.activeElement;
    const field = ['draft', 'search', 'decision-query', 'channel-query', 'github-query'].includes(focused?.id) ? focused.id : '';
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
    sparkAvailable = !!sparkContext();
    canvas.innerHTML = v.shell({ ...state, details, sparkAvailable, sparkOpening, offlineCache: !online && cachedPage }, pageMarkup);
    if (phone) {
      const draft = root.getElementById('draft');
      if (draft?.value) fitDraft(draft);
    }
    if (phone && state.path === '/settings') {
      canvas.querySelector('.tabs [aria-current="page"]')?.scrollIntoView({ block: 'nearest', inline: 'nearest' });
    }
    const viewport = root.querySelector(scrollTarget);
    if (viewport) viewport.scrollTop = phone ? phoneScrollPositions.get(phoneRoute) || 0 : scroll;
    if (phone) renderedPhoneRoute = phoneRoute;
    if (phone && state.path === '/decisions') {
      const current = canvas.querySelector('.channel-strip [aria-pressed="true"]');
      current?.scrollIntoView({block:'nearest',inline:'nearest'});
    }
    const nextTranscript = root.querySelector('.transcript');
    if (nextTranscript) nextTranscript.scrollTop = atEnd ? nextTranscript.scrollHeight : previousMessages;
    if (state.path === '/search') paintSearch();
    if (field) {
      const target = root.getElementById(field);
      target?.focus({ preventScroll: true });
      if (selection[0] !== null) target?.setSelectionRange(...selection);
      if (reopenMentions && target) suggestMentions(target);
    }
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
    const localPage = phone && (cachedPage || state.path === '/more' || (state.workspace && (state.path === '/dashboard' || (state.path === '/chat' && !state.thread))));
    if (!online && !localPage) return pageState('WifiOff', 'Can’t reach your workspace', 'Check your internet connection, then reload Omnix.', v.button('Reload workspace', 'reload', 'RefreshCw', 'primary'));
    if (bootstrapError) return pageState('CircleAlert', 'Couldn’t open your workspace', bootstrapError, v.button('Try again', 'bootstrap', 'RefreshCw', 'primary'));
    if (booting) return v.loadingPage(state, data.flags[state.path]);
    if (state.path === '/workspace') return v.workspaces(state);
    if (state.path === '/settings') return settingsPage();
    if (phone && state.path === '/more') return v.more();
    if (!state.workspace) return pageState('FolderOpen', 'Set up a workspace', 'Create a workspace for your team, or check for invitations sent to the email address you signed in with.', v.tools(v.button('Create workspace', 'create-workspace', 'Plus', 'primary'), v.button('Join a workspace', 'invitations')));
    if (dataError) return pageState('CircleAlert', 'Couldn’t open ' + v.labels[state.path], dataError, v.button('Try again', 'reload-page', 'RefreshCw', 'primary'));
    if (loading && state.path !== '/dashboard' && !(state.path === '/chat' && !state.thread)) return v.loadingPage(state, data.flags[state.path]);
    if (phone && state.streaming && !state.thread) return v.thread({ ...state, thread: { title: 'New chat' } });
    if (state.path === '/dashboard') return v.home(state, loading);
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
        if (item && phone && state.path === '/decisions') return v.decisionDetail(state,item,data.detail(state.path,item));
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
    awaitingProvider = null;
    closeMentions();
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
    const pathname = route.split('?')[0];
    const path = githubTabs[pathname] ? '/github' : pathname;
    const previous = routeViews.get(routeKey(path));
    state.threadRoot = phone && path === '/conversations' ? new URL(route, location.origin).searchParams.get('thread') : null;
    Object.assign(state, { route, path, tab: '', filter: '', sort: '', period: path === '/analytics' ? 'Last 30 days' : '', board: false, query: '' }, previous);
    if (!phone && path === '/github') {
      Object.assign(state, { tab: githubTabs[pathname] || 'Issues', filter: '', githubQuery: '', githubPage: 1 });
    }
    state.draft = drafts.get(routeKey(route)) ?? resume?.draft(state.user, state.workspace?.id, route) ?? '';
    if (phone && !state.draft && new URL(route, location.origin).searchParams.get('starter') === 'release') state.draft = 'Summarize release readiness.';
    state.attachments = [];
    state.thread = null;
    state.channel = null;
    state.messages = [];
    state.evidence = '';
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

  // The hierarchy response only nests one level. The flat endpoint includes every accessible descendant.
  function readWorkspaces() {
    if (workspaceRead) return workspaceRead;
    workspaceError = '';
    const load = async () => {
      if (phone) {
        try {
          const items = await api.get('/workspaces');
          if (Array.isArray(items)) return flatten(items);
        } catch (error) {
          // Only fall back for older servers without the flat endpoint.
          if (![404, 405].includes(error?.status)) throw error;
        }
      }
      return flatten(await api.get('/workspaces/hierarchy'));
    };
    workspaceRead = load().catch(error => {
      workspaceError = errorMessage(error);
      throw error;
    }).finally(() => { workspaceRead = null; });
    return workspaceRead;
  }

  async function bootstrap(context) {
    if (booting) return;
    session = context;
    state.user = context.user;
    confirmedProfileUser = null;
    state.profile = context.profile ? { ...context.profile } : null;
    if (!phone && state.profile) state.profile.avatar_url = null;
    booting = true;
    bootstrapError = '';
    retryOnReconnect = false;
    const saved = resume?.read(context.user).workspace;
    const restored = resume?.fresh(saved) && saved.item.id === context.workspace;
    if (restored) {
      state.workspace = saved.item;
      state.workspaces = [saved.item];
      booting = false;
      navigate(state.route, { replace: true, preserve: false });
    } else render();
    api.get('/profile').then(profile => {
      if (api.context()?.user !== context.user || session !== context) return;
      const resolved = Object.fromEntries(Object.entries(profile || {}).filter(([, value]) => value != null));
      if (profile?.user_id && profile.user_id !== context.user) return;
      state.profile = { ...context.profile, ...resolved };
      if (!phone || profile?.avatar_url === null) state.profile.avatar_url = profile?.avatar_url ?? null;
      const account = dialog.querySelector('.phone-profile');
      if (phone && account) account.innerHTML = v.profileIdentity(state);
      confirmedProfileUser = context.user;
      if (!booting && (!phone || state.path === '/settings' || state.path === '/team' || state.channel)) render();
    }).catch(() => {});
    try {
      const workspaces = await readWorkspaces();
      if (api.context()?.user !== context.user || session !== context) return;
      state.workspaces = workspaces;
      state.workspace = state.workspaces.find(workspace => workspace.id === context.workspace) || state.workspaces[0] || null;
      if (saved && saved.item.id !== state.workspace?.id) {
        if (dialog?.open) dialog.close();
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
        if (dialog?.open) dialog.close();
        pageRequest?.abort();
        searchRequest?.abort();
        sidebarRequest?.abort();
        activeStream?.abort();
        clearWorkspaceReads();
        resume?.clear(context.user);
        state.workspaces = [];
        state.recents = [];
        state.workspace = null;
        cachedPage = false;
      }
      if (!state.workspace) {
        bootstrapError = errorMessage(error);
        retryOnReconnect = transientRead(error);
      }
    } finally {
      // Drop speculative reads if the saved workspace is no longer accessible.
      if (context.workspace && context.workspace !== state.workspace?.id) {
        for (const [key, entry] of reads) {
          if (entry.user === context.user && entry.workspace === context.workspace) reads.delete(key);
        }
      }
      booting = false;
      if (dialog.open && dialog.matches('.phone-workspace-switcher, .workspace-switcher')) paintWorkspaces();
      if (bootstrapError || (restored && (state.path === '/workspace' || state.workspace?.name !== saved.item.name))) render();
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

  function switchWorkspace(id, keepPage = false) {
    const selected = state.workspaces.find(workspace => workspace.id === id);
    if (!selected) return;
    if (keepPage && id === state.workspace?.id) return closeDialog();
    saveRoute();
    activeStream?.abort();
    sidebarRequest?.abort();
    // Keep the section, but never carry a record or conversation ID into another workspace.
    const destination = keepPage || (phone && state.path === '/conversations') ? state.path : homeRoute;
    state.workspace = selected;
    state.recents = [];
    state.unread = 0;
    state.work = [];
    state.attention = [];
    setWorkspace(id);
    navigate(destination, { preserve: false });
    refreshSidebar();
  }

  function warmDestination(event) {
    const target = event.target.closest?.('[data-action^="nav:"]');
    if (!target || target.contains(event.relatedTarget)) return;
    const workspace = state.workspace?.id;
    if (!workspace || !online) return;
    const path = asRoute(target.dataset.action.slice(4)).split('?')[0];
    clearTimeout(warmTimer);
    if (path === '/github' || (!data.flags[path] && !['/conversations','/analytics','/dashboard','/notifications'].includes(path))) return;
    const user = state.user;
    warmTimer = setTimeout(() => {
      if (api.context()?.user !== user || state.workspace?.id !== workspace || !target.isConnected || state.path === path) return;
      const recent = pages.get(routeKey(path));
      if (recent && Date.now() - recent.updated < freshFor) return;
      const get = name => api.get(data.scoped(workspace, name), { workspace });
      let requests;
      if (path === '/analytics' || path === '/dashboard') {
        requests = ['/history','/decisions','/tasks'].map(route => data.list(route, workspace));
        if (path === '/dashboard') requests.push(get('mentions'));
      } else if (path === '/notifications') {
        requests = [get('mentions'), get('activity'), api.get('/workspace-invites', { workspace })];
      } else requests = [path === '/conversations' ? get('channels') : data.list(path, workspace)];
      Promise.allSettled(requests);
    }, 100);
  }

  async function openDrawer() {
    showDialog('Omnix', v.drawer(state));
    dialog.classList.add('workspace-drawer');
    const list = dialog.querySelector('#recent-chats');
    const workspace = state.workspace?.id;
    if (!workspace) return;
    const scope = scopeKey();
    const current = () => list.isConnected && dialog.open && scope === scopeKey() && api.context()?.user === state.user;
    if (!state.recents.length) list.innerHTML = v.loadingList('recent chats');
    try {
      const chats = await data.list('/history', workspace);
      if (!current()) return;
      state.recents = chats.filter(chat => !chat.is_archived).slice(0, 8);
      list.innerHTML = v.recentChats(state) || 'No chats yet.';
    } catch (error) {
      if (!current()) return;
      if ([401, 403].includes(error?.status)) state.recents = [];
      if (!state.recents.length) list.textContent = 'Couldn’t load recent chats.';
    }
  }

  async function refreshSidebar() {
    if (phone) return; // Mobile history loads only when its drawer opens.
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
    if (error?.status === 403) return 'You do not have permission for this change in this workspace.';
    if ([400,422].includes(error?.status)) return 'Check the details you entered and try again.';
    if (error?.status === 409) return state.path === '/sources' ? 'Source busy or protected. Refresh or add a new connection.' : 'This changed or expired. Refresh and try again.';
    if (error?.status === 405) return 'This server does not support that change yet.';
    if (error?.status === 404) return 'This item is unavailable in the current workspace.';
    return 'Check your connection and try again.';
  }

  function channelSeenKey(channel) {
    return 'omnix.seen.' + scopeKey() + '.' + channel.id;
  }

  function channelState(item) {
    const read = Math.max(Date.parse(item.last_read_at) || 0, Number(stored(channelSeenKey(item))) || 0);
    const latest = Date.parse(item.last_message_at);
    const unread = latest ? latest > read && (read > 0 || item.unread_count !== 0) : item.unread_count > 0;
    return { ...item, unread };
  }

  function markChannelSeen(channel, messages) {
    const latest = Math.max(Date.parse(channel.last_message_at) || 0, Date.parse(messages.at(-1)?.created_at) || 0);
    if (latest) {
      try { store(channelSeenKey(channel), String(latest)); } catch { /* Storage may be unavailable. */ }
    }
  }

  function messagesPath(workspace, channel, thread, offset = 0) {
    const path = data.scoped(workspace, 'channels/' + encodeURIComponent(channel) + '/messages');
    const params = new URLSearchParams();
    if (thread) params.set('thread_root_id',thread);
    if (offset) params.set('offset',String(offset));
    return path + (params.size ? '?' + params : '');
  }

  // Fetch only the open conversation. Preserve the composer and the reader's scroll anchor.
  let refreshingChat = false;
  async function refreshChat(older = false) {
    if (refreshingChat || !online || doc.hidden || loading || dataError || state.busy || !state.channel || state.path !== '/conversations') return;
    const pending = pageRequest;
    const {channel,threadRoot,workspace,messages} = state;
    const offset = older ? messages.length - (threadRoot ? 1 : 0) : 0;
    const pageOffset = threadRoot && !older ? Math.max(0, messages.length - 61) : offset;
    refreshingChat = true;
    try {
      const items = data.array(await transport.get(messagesPath(workspace.id,channel.id,threadRoot,pageOffset),
        {workspace: workspace.id, signal:pending.signal}));
      if (pending !== pageRequest || state.busy || api.context()?.user !== state.user) return;
      const log = root.querySelector('.room-chat .transcript');
      if (!log) return;
      const current = new Map(messages.map(item => [item.id,item]));
      const batch = items.slice(threadRoot ? 1 : 0);
      if (older || threadRoot || batch.length === 60 && messages.length < 60) state.hasOlder = batch.length === 60;
      if (older && !threadRoot) {
        state.messages = [...batch.filter(item => !current.has(item.id)), ...messages];
      } else {
        const changed = items.some(item => {
          const old = current.get(item.id);
          return !old || old.updated_at !== item.updated_at || old.thread_reply_count !== item.thread_reply_count;
        });
        if (!older && !changed) return;
        for (const item of items) current.set(item.id,item);
        state.messages = [...current.values()];
      }
      const height = log.scrollHeight;
      const top = log.scrollTop;
      const follow = !older && height - top - log.clientHeight < 60;
      log.innerHTML = v.chatMessages(state);
      log.scrollTop = follow ? log.scrollHeight : older && !threadRoot ? top + log.scrollHeight - height : top;
      if (follow && !threadRoot) markChannelSeen(channel, state.messages);
    } catch (error) {
      if (pending !== pageRequest) return;
      if ([401,403,404].includes(error?.status)) {
        clearWorkspaceReads();
        state.messages = [];
        state.channel = null;
        dataError = errorMessage(error);
        render();
      } else if (older) showMessage(errorMessage(error));
    } finally {
      refreshingChat = false;
    }
  }

  // Private repository data lives only for this page visit. A new visit must
  // recheck access even when the workspace and repository name haven't changed.
  async function githubRead(resource, query, workspace, pending) {
    const controller = new AbortController();
    const abort = () => controller.abort();
    pending.signal.addEventListener('abort', abort, { once: true });
    const timer = setTimeout(abort, readTimeout);
    try {
      return await transport.get(data.integration(workspace, resource) + query, {workspace, signal:controller.signal});
    } finally {
      clearTimeout(timer);
      pending.signal.removeEventListener('abort', abort);
    }
  }

  function readIssues(workspace, pending) {
    return githubRead('issues', '&state=all', workspace, pending)
      .then(items => ({ items }), error => ({ error }));
  }

  async function showIssues(pending, result) {
    const { github, user, workspace } = state;
    state.loadingIssues = true;
    const { items, error } = await result;
    if (pageRequest !== pending || pending.signal.aborted || api.context()?.user !== user || state.workspace?.id !== workspace.id) return;
    state.loadingIssues = false;
    state.issuesLoaded = true;
    if (error) {
      if ([401,403,404].includes(error.status)) {
        pageData = null;
        state.github = null;
        dataError = errorMessage(error);
        clearWorkspaceReads(user, workspace.id);
      } else state.issueError = errorMessage(error);
    } else {
      const matches = data.array(items).filter(item => item.workspace_id === workspace.id &&
        item.repository_full_name === github.repository_full_name && item.issue_number);
      pageData = [...pageData, ...matches];
    }
    if (state.tab === 'Issues' || dataError) render();
  }

  function switchGithubTab(tab) {
    if (state.github?.inherited || tab === state.tab) return;
    const route = tab === 'Issues' ? '/github/issues' : '/github/pulls';
    history.pushState({ ...history.state, omnixDesktop:true }, '', route);
    Object.assign(state, { tab, route, filter:'', githubQuery:'', githubPage:1 });
    if (tab === 'Issues' && !state.issuesLoaded && !state.loadingIssues) {
      showIssues(pageRequest, readIssues(state.workspace.id, pageRequest));
    }
    render();
    root.querySelector('[data-action="tab:' + tab + '"]')?.focus({preventScroll:true});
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
    const params = new URL(currentRoute, location.origin).searchParams;
    const recent = pages.get(key);
    const liveChat = phone && path === '/conversations' && online;
    const durable = resume && ((path === '/chat' && params.has('conversation')) || durableRecords.has(path));
    let cached = !liveChat && recent && Date.now() - recent.updated < retainFor ? recent : null;
    if (!cached && workspace && durable) {
      const saved = resume.read(currentUser, workspace.id).pages?.[pageRoute];
      if (resume.fresh(saved)) cached = saved;
    }
    const visible = !!cached;
    cachedPage = visible;
    const valid = () => !pending.signal.aborted && pageRequest === pending && api.context()?.user === currentUser;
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
    if (phone && (path === '/dashboard' || (path === '/chat' && !state.thread) || path === '/more')) {
      loading = false;
      return;
    }
    if (!workspace || (!online && phone) || (!liveChat && path !== '/integrations' && !refresh && recent && Date.now() - recent.updated < freshFor)) return;
    try {
      if (path === '/github' && !phone) {
        Object.assign(state, { github:null, issueError:'', loadingIssues:false, issuesLoaded:false });
        // Only root workspaces can see issues. The API scopes both reads to the
        // selected repository. Never display speculative results before validation.
        const issues = state.tab === 'Issues' && !workspace.parent_workspace_id
          ? readIssues(workspace.id, pending) : null;
        const github = await githubRead('connection', '&include_pull_requests=true', workspace.id, pending);
        if (!valid()) return;
        const inherited = !!(github?.inherited || workspace.parent_workspace_id);
        if (github?.repository_full_name) {
          const expected = inherited ? workspace.parent_workspace_id : workspace.id;
          const names = github.repository_full_name.split('/');
          if ((expected && github.workspace_id !== expected) || names.length !== 2 ||
              names.some(name => !/^[\w.-]{1,100}$/.test(name) || name === '.' || name === '..')) {
            throw Object.assign(new Error('Repository unavailable.'), {status:403});
          }
          state.github = { ...github, inherited, can_sync: !inherited && github.can_sync };
          if (inherited) state.tab = 'Pull requests';
          pageData = data.array(github.pull_requests);
          if (issues && !inherited) showIssues(pending, issues);
        } else pageData = [];
      } else if (path === '/github') {
        // Recheck parent access before displaying private repository content.
        const read = (resource, query) => transport.get(data.integration(workspace.id, resource) + query,
          {workspace: workspace.id, signal: pending.signal});
        const github = await read('connection', '&include_pull_requests=true');
        if (!valid()) return;
        const issues = github?.repository_full_name && !github.inherited
          ? await read('issues', '&repository=' + encodeURIComponent(github.repository_full_name)) : [];
        if (valid()) {
          state.github = github;
          if (github?.inherited) state.tab = '';
          pageData = [...data.array(github?.pull_requests), ...data.array(issues)];
        }
      } else if (data.flags[path]) {
        const list = await data.list(path, workspace.id, pending.signal, phone);
        if (valid()) pageData = path === '/tasks' ? list.map(item => ({ ...item, priority: item.priority || stored('omnix.desktop.priority.' + scopeKey() + '.' + item.id) })) : list;
      } else if (path === '/dashboard') {
        const items = pageData || [[], [], [], []];
        let frame;
        const results = await Promise.allSettled([data.list('/history', workspace.id, pending.signal), data.list('/decisions', workspace.id, pending.signal), data.list('/tasks', workspace.id, pending.signal), get(data.scoped(workspace.id, 'mentions'))].map(async (read, index) => {
          const result = await read;
          if (!valid()) return;
          items[index] = data.array(result);
          if (!visible && !frame) {
            frame = requestAnimationFrame(() => {
              frame = null;
              if (!valid() || !loading) return;
              homeData(items);
              render();
            });
          }
        }));
        if (valid()) {
          if (results.every(result => result.status === 'rejected')) throw results[0].reason;
          if (visible && results.some(result => result.status === 'rejected')) return;
          pageData = items;
          homeData(items);
        }
      } else if (path === '/conversations') {
        const read = liveChat ? url => transport.get(url,{workspace:workspace.id,signal:pending.signal}) : get;
        const id = params.get('id');
        const messagesFor = channelId => read(messagesPath(workspace.id, channelId, state.threadRoot));
        // A linked channel is known up front. Still require a matching active
        // channel before showing messages or advancing the read marker.
        const linked = id && /^[a-zA-Z0-9_-]+$/.test(id);
        const [list, batch] = await Promise.all([
          read(data.scoped(workspace.id, 'channels')),
          linked ? messagesFor(id) : null,
        ]);
        if (!valid()) return;
        const channels = data.array(list).filter(item => !item.is_archived);
        const channel = channels.find(item => item.id === id) || (!phone && id === null ? channels[0] : null);
        if (phone && id !== null && !channel) throw Object.assign(new Error(),{status:404});
        const messages = channel ? data.array(linked ? batch : await messagesFor(channel.id)) : [];
        if (valid()) {
          if (phone && channel && !state.threadRoot) markChannelSeen(channel,messages);
          pageData = phone ? channels.map(channelState) : channels;
          Object.assign(state, {channels:pageData, channel, messages, hasOlder:messages.length === (state.threadRoot ? 61 : 60)});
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
        requestSearch();
      } else if (path === '/analytics') {
        const requests = ['/history', '/decisions', '/tasks'].map(route => data.list(route, workspace.id, pending.signal));
        const results = await Promise.all(requests.map(read => phone ? read.catch(error => {
          if ([401, 403].includes(error?.status)) throw error;
          return null;
        }) : read));
        if (results.every(list => list === null)) throw new Error('Activity unavailable');
        if (valid()) {
          pageData = results;
          analyticsData();
          if (results.includes(null)) { pages.delete(key); return; }
        }
      } else if (path === '/integrations') {
        const readConnection = async (provider,label) => {
          try {
            const connection = await transport.get('/integrations/' + provider + '/connection?workspace_id=' + encodeURIComponent(workspace.id) + '&include_setup=true',
              {workspace:workspace.id,signal:pending.signal});
            return connection && { connected: !connection.confirmation, ...connection };
          } catch (error) {
            if (error?.status === 401) throw error;
            if (provider === 'github' && error?.status === 404 && workspace.parent_workspace_id)
              return {error:'GitHub requires access to the super workspace.'};
            return {error:providerError(label,error)};
          }
        };
        const [github, slack] = await Promise.all([readConnection('github','GitHub'),readConnection('slack','Slack')]);
        if (valid()) Object.assign(state,{github,slack});
      }
      if (valid() && path !== '/github' && (data.flags[path] || ['/dashboard', '/conversations', '/notifications', '/analytics', '/integrations'].includes(path) || (path === '/chat' && state.thread))) {
        const fields = {
          '/dashboard': ['work', 'attention'], '/chat': ['thread', 'messages'],
          '/conversations': ['channels', 'channel', 'messages', 'hasOlder'], '/integrations': ['github','slack'],
        }[path] || [];
        const view = Object.fromEntries(fields.map(field => [field, state[field]]));
        const entry = { scope, updated: Date.now(), data: structuredClone(pageData), view: structuredClone(view) };
        pages.set(key, entry);
        if (durable) resume.savePage(currentUser, workspace.id, pageRoute, entry);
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
    // Select the three displayed records before formatting dates or building rows.
    const work = [];
    function collect(items, path, label, icon) {
      for (const item of items) {
        if (path === '/history' && item.is_archived) continue;
        const updated = item.updated_at || item.created_at || '';
        const index = work.findIndex(row => updated.localeCompare(row.updated) > 0);
        if (index < 0 && work.length === 3) continue;
        work.splice(index < 0 ? work.length : index, 0, { item, path, label, icon, updated });
        if (work.length > 3) work.pop();
      }
    }
    collect(chats, '/history', 'AI chat', 'MessagesSquare');
    collect(decisions, '/decisions', 'Decision', 'BookOpen');
    collect(tasks, '/tasks', 'Task', 'ListTodo');
    const recent = ({ item, path, label, icon, updated }) => {
      const row = data.viewRow(path, item, state);
      return { title: row.title, subtitle: label + ' · ' + v.date(updated), route: row.route, icon, updated };
    };
    state.work = work.map(recent);
    const assigned = tasks.filter(task => task.owner_user_id === state.user && task.due_date && task.status !== 'complete')
      .sort((a, b) => a.due_date.localeCompare(b.due_date)).slice(0, 3);
    state.attention = assigned.map(item => recent({ item, path: '/tasks', label: 'Task', icon: 'ListTodo', updated: item.updated_at || item.created_at || '' }));
    for (const item of mentions) {
      if (state.attention.length === 3) break;
      if (item.read_at) continue;
      const route = asRoute(item.source_url);
      if (route) state.attention.push({ title: item.source_title, subtitle: 'Mention · ' + v.date(item.created_at), route, icon: 'Inbox' });
    }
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
    if (phone) {
      state.activity = v.activityData([chats, decisions, tasks], days);
      return;
    }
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
    if (searchCursor === null) {
      target.innerHTML = v.searchResults(state, visible, searchPending, searchError);
    } else {
      const rows = visible.length ? v.searchResults(state, visible, false, '')
        : v.state('Search', 'No matches on the pages loaded so far', 'Load more results or change your filters.');
      const notice = searchError ? v.notice('Could not load more results', searchError) : '';
      const label = searchPending ? 'Loading more…' : searchError ? 'Retry' : 'Load more results';
      const more = v.button(label, 'search-more', '', '', false, searchPending ? 'disabled' : '');
      target.innerHTML = rows + notice + v.tools(more);
    }
    const query = state.query.trim();
    if (!query || !visible.length) return;
    const pattern = new RegExp('(' + query.replace(/[.*+?^${}()|[\]\\]/g, '\\$&') + ')', 'iu');
    target.querySelectorAll('button.record-row > .grow').forEach((body, index) => {
      const item = visible[index];
      const text = item.preview || item.context;
      if (!text) return;
      const parts = String(text).split(pattern);
      if (parts.length === 1) return;
      // Phone rows already use the subtitle for the result type.
      const preview = phone ? doc.createElement('small') : body.querySelector('small');
      preview.replaceChildren();
      parts.forEach((part, i) => {
        if (i % 2) {
          const mark = doc.createElement('mark');
          mark.textContent = part;
          preview.append(mark);
        } else preview.append(part);
      });
      if (phone) body.append(preview);
    });
  }

  function requestSearch(cursor = 0) {
    searchRequest?.abort();
    clearTimeout(searchTimer);
    if (!cursor) {
      searchItems = [];
      searchCursor = null;
    }
    searchError = '';
    const query = state.query.trim();
    searchPending = !!query;
    paintSearch();
    if (!query) return;
    const workspace = state.workspace.id;
    const scope = scopeKey();
    const pending = new AbortController();
    searchRequest = pending;
    const current = () => !pending.signal.aborted && scope === scopeKey() && api.context()?.user === state.user;
    async function load() {
      try {
        const page = await data.search(workspace, query, pending.signal, cursor);
        if (!current()) return;
        const combined = new Map();
        for (const item of [...searchItems, ...page.items]) {
          combined.set(item.type + ':' + (item.id ?? item.route), item);
        }
        searchItems = [...combined.values()];
        searchCursor = page.nextCursor;
      } catch (error) {
        if (!current()) return;
        if ([401, 403, 404].includes(error?.status)) {
          searchItems = [];
          searchCursor = null;
        }
        searchError = errorMessage(error);
      } finally {
        if (current()) {
          searchPending = false;
          paintSearch();
        }
      }
    }
    if (cursor) load();
    else searchTimer = setTimeout(load, 200);
  }

  function showMessage(text) {
    feedback.textContent = text;
    clearTimeout(toastTimer);
    toastTimer = setTimeout(() => { feedback.textContent = ''; }, 4200);
  }

  function showDialog(title, body, { anchor, submit, description = '', closeButton = true } = {}) {
    dialogOrigin = root.activeElement;
    dialogSubmit = submit;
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

  function paintWorkspaces() {
    const menu = dialog.querySelector('.menu-list');
    const expanded = new Set(Array.from(menu.querySelectorAll('[aria-expanded="true"]'), el => el.dataset.parent));
    const query = dialog.querySelector('#workspace-query')?.value.trim().toLowerCase() || '';
    menu.innerHTML = workspaceChoices(expanded, query);
  }

  async function switcher() {
    const list = '<div class="menu-list"></div>';
    if (!phone) {
      const search = '<label class="field">Find a workspace<input id="workspace-query" type="search" placeholder="Search workspace or subspace…" autocomplete="off" autofocus></label>';
      const actions = v.go('Manage workspaces', '/workspace') + v.button('Close', 'close');
      showDialog('Switch workspace', search + list + '<footer>' + actions + '</footer>', {
        description: 'Choose the context for your work.', closeButton: false,
      });
      dialog.classList.add('workspace-switcher');
      paintWorkspaces();
      root.getElementById('workspace-query').focus();
      if (!workspaceError) return;
    } else {
      showDialog('Switch workspace', list + '<footer>' + v.go('Manage workspaces', '/workspace', 'Settings', 'plain') + '</footer>');
      dialog.classList.add('phone-workspace-switcher');
    }
    const menu = dialog.querySelector('.menu-list');
    const user = state.user;
    const pending = readWorkspaces();
    paintWorkspaces();
    try {
      const items = await pending;
      if (user !== api.context()?.user) return;
      state.workspaces = items;
      if (state.path === '/workspace') render();
    } catch (error) {
      if ([401,403].includes(error?.status)) {
        closeDialog();
        if (api.context()?.user === user) bootstrap(api.context());
        return;
      }
    }
    if (menu.isConnected && dialog.open) paintWorkspaces();
  }

  function workspaceChoices(expanded, query) {
    function workspaceButton(item, parent, childMatch) {
      const selected = item.id === state.workspace?.id;
      if (!phone) {
        const members = Number.isInteger(item.member_count) ? ' · ' + item.member_count + (item.member_count === 1 ? ' member' : ' members') : '';
        const detail = childMatch ? 'Matching subspace inside' : parent ? parent.name + ' / ' + item.name : 'Root workspace' + members;
        return `<button type="button" data-action="workspace:${v.escape(item.id)}" class="${selected ? 'selected' : 'plain'}" aria-label="Switch to ${v.escape(item.name)}" aria-pressed="${selected}">
          <span class="grow"><strong>${v.escape(item.name)}</strong><small>${v.escape(detail)}</small></span>${selected ? v.icon('Check') : ''}</button>`;
      }
      const words = item.name.trim().split(/\s+/);
      const initials = (words.length === 1 ? words[0].slice(0, 2) : words.slice(0, 2).map(word => word[0]).join('')).toUpperCase();
      return `<button type="button" data-action="workspace:${v.escape(item.id)}" class="${selected ? 'selected' : 'plain'}" ${selected ? 'aria-current="true"' : ''}><span class="avatar" aria-hidden="true">${v.escape(initials)}</span><strong class="grow">${v.escape(item.name)}</strong>${selected ? v.icon('Check') : ''}</button>`;
    }
    const status = workspaceRead ? '<small role="status">Checking workspaces…</small>'
      : workspaceError ? '<p role="alert">' + v.escape(workspaceError) + '</p>' + v.button('Retry','switch','RefreshCw','plain') : '';
    const children = new Map();
    const byId = new Map(state.workspaces.map(item => [item.id,item]));
    for (const item of byId.values()) {
      const parent = byId.has(item.parent_workspace_id) ? item.parent_workspace_id : null;
      if (!children.has(parent)) children.set(parent, []);
      children.get(parent).push(item);
    }
    const shown = new Set();
    function branch(item, includeAll = false) {
      if (shown.has(item.id)) return '';
      shown.add(item.id);
      const items = children.get(item.id) || [];
      const group = 'workspace-children-' + shown.size;
      const match = includeAll || !query || item.name.toLowerCase().includes(query);
      const nested = items.map(child => branch(child, match)).join('');
      if (!match && !nested) return '';
      const open = expanded.has(item.id);
      const expand = nested ? v.button('Subspaces in ' + item.name, 'workspace-expand',phone ? 'ChevronDown' : 'ChevronRight','plain',true,
        'data-parent="' + v.escape(item.id) + '" aria-expanded="' + open + '" aria-controls="' + group + '"') : '';
      return '<div><div class="workspace-option">' + workspaceButton(item, byId.get(item.parent_workspace_id), !match) + expand + '</div>' +
        (nested ? '<div class="workspace-children" id="' + group + '"' + (open ? '' : ' hidden') + '>' + nested + '</div>' : '') + '</div>';
    }
    const tree = (children.get(null) || []).map(item => branch(item)).join('') + [...byId.values()].map(item => branch(item)).join('');
    const empty = query ? 'No workspaces match your search.' : 'No workspaces available.';
    return (tree || (!status ? '<p role="status">' + empty + '</p>' : '')) + status;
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
    const mentionable = key === 'content' || (state.path === '/decisions' && ['description','decision_reason'].includes(key));
    const attrs = (mentionable ? 'data-mentions ' : '') + `name="${v.escape(key)}" ${required ? 'required' : ''}`;
    const input = options ? `<select ${attrs}>${options.map(([name, key]) => `<option value="${v.escape(key)}" ${key === value ? 'selected' : ''}>${v.escape(name)}</option>`).join('')}</select>` : type === 'textarea' ? `<textarea ${attrs} maxlength="${max}">${v.escape(value)}</textarea>` : `<input ${attrs} type="${type}" value="${type === 'file' ? '' : v.escape(value)}" maxlength="${max}">`;
    const hint = mentionable ? '<small>Type @ to mention a teammate</small>' : '';
    return `<label class="field">${v.escape(label)}${input}${hint}</label>`;
  }

  function form(title, description, fields, action, handler) {
    showDialog(title, `<form id="dialog-form" class="stack">${fields}<p class="notice error" id="form-error" role="alert" hidden></p><div class="dialog-actions">${v.button('Cancel', 'close', '', 'plain')}<button type="submit" class="primary">${v.escape(action)}</button></div></form>`, { description, submit: handler });
  }

  function linkGithubIssue(id) {
    const issue = data.array(pageData).find(item => item.id === id && item.issue_number);
    if (!issue || state.github?.inherited || issue.workspace_id !== state.workspace.id) return;
    const pending = pageRequest;
    const scope = scopeKey();
    const current = () => pageRequest === pending && !pending.signal.aborted &&
      scopeKey() === scope && api.context()?.user === state.user;
    const types = [['Task','task'], ['Decision','decision'], ['Initiative','initiative']];
    form('Link issue #' + issue.issue_number, issue.title, field('Record type','type',{ options:types }), 'Continue', async values => {
      const type = values.get('type');
      if (!current() || !types.some(([, key]) => key === type)) return;
      const handler = dialogSubmit;
      const records = await data.list('/' + type + 's', issue.workspace_id, pending.signal);
      if (!current() || dialogSubmit !== handler) return;
      const options = records.filter(record => record.workspace_id === issue.workspace_id &&
        !data.array(issue.links).some(link => link.linked_type === type && link.linked_id === record.id))
        .map(record => [record.title, record.id]);
      if (!options.length) {
        showDialog('No records available', '<p>All available records of this type are already linked, or none exist in this workspace.</p>');
        return;
      }
      form('Link issue #' + issue.issue_number, issue.title, field('Workspace record','record',
        { options:[['Choose a ' + type, ''], ...options], required:true }), 'Link record', async selection => {
          const linked_id = selection.get('record');
          if (!current() || !options.some(([, key]) => key === linked_id)) return;
          const body = { linked_type:type, linked_id };
          await request(data.integration(issue.workspace_id, 'issues/' + encodeURIComponent(id) + '/links'), {method:'POST', body});
          if (!current()) return;
          issue.links = [...data.array(issue.links), body];
          render();
          showMessage('Linked issue #' + issue.issue_number + ' to ' + type + '.');
        });
    });
  }

  function selectedRecord() {
    const id = new URL(state.route, location.origin).searchParams.get('id');
    return data.array(pageData).find(item => item.id === id);
  }

  const connectorNames = {knowledge_link:'Knowledge link',file_repository:'Repository',
    company_drive:'Google Drive or shared folder',external_database:'Database'};
  const roles = [['Workspace member','member'],['Team Lead','team_lead'],['Operational Lead','co_owner']];

  function connectorForm(type, existing) {
    const workspace = state.workspace.id;
    const config = existing?.config || {};
    const input = (label, key, required = false) => field(label,key,{value:config[key] || '',required,max:1024});
    let fields = field('Name','display_name',{value:existing?.display_name || '',max:160});
    if (type === 'external_database') {
      const engines = ['postgres','mysql','mssql','snowflake','bigquery','redshift','other'];
      fields += field('Engine','engine',{value:config.engine,options:engines.map(key => [key,key])}) +
        input('Host','host',true) + input('Database','database',true) + input('Port','port') + input('Schema','schema');
    } else if (type === 'file_repository') {
      fields += input('Repository URL or path','repository',true) + input('Branch','branch');
    } else fields += input(type === 'company_drive' ? 'Shared folder URL' : 'Public URL','url',true);
    fields += input('Notes','notes');
    form(connectorNames[type], (type === 'knowledge_link' ? 'Public pages can sync when reachable.' :
      'Save a setup request. Authentication may be needed before syncing.') + ' Leave passwords and keys out.',
      fields, existing ? 'Save changes' : 'Add source', async values => {
        if (workspace !== state.workspace?.id) return;
        const {display_name,...config} = Object.fromEntries(Array.from(values, ([k,v]) => [k,v.trim()]));
        if (['external_database','file_repository'].includes(type)) config.auth_mode = existing?.config?.auth_mode || 'needs_setup';
        await request('/connectors' + (existing ? '/' + encodeURIComponent(existing.id) : ''), {
          method:existing ? 'PATCH' : 'POST',body:{workspace_id:workspace,connector_type:type,display_name,config}
        });
        state.tab = 'Connections';
        await loadPage(true);
      });
  }

  function openMember(id) {
    const person = data.array(pageData).find(item => item.user_id === id && !item.status);
    if (!person || person.role === 'founder' || person.user_id === state.user) return;
    const workspace = state.workspace;
    if (!['founder','owner','super_founder'].includes(workspace.current_user_role) ||
        ['founder','owner','super_founder'].includes(person.role) || person.user_id === workspace.user_id ||
        (workspace.parent_workspace_id && workspace.is_global)) return;
    const scoped = workspace.parent_workspace_id;
    const canonical = role => {
      if (role === 'team_lead') return role;
      if (['sub_leader','co_owner'].includes(role)) return scoped ? 'sub_leader' : 'co_owner';
      return scoped ? 'sub_member' : 'member';
    };
    const options = roles.map(([label, role]) => [label,canonical(role)]);
    const current = canonical(person.role);
    form('Edit team member',person.full_name || person.email || person.handle,
      field('Role','role',{value:current,options}) +
      field('Level or job title','operational_label',{value:person.operational_label || '',max:80}),
      'Save changes',async values => {
        if (workspace.id !== state.workspace?.id) return;
        await request(resource('members/' + encodeURIComponent(id)),{method:'PATCH',body:{
          role:values.get('role') === current ? person.role : values.get('role'),
          operational_label:values.get('operational_label').trim() || null
        }});
        await loadPage(true);
      });
  }

  function providerError(provider, error) {
    if (error?.status === 401) return errorMessage(error);
    if (error?.status === 403) return 'Ask a workspace manager to connect ' + provider + '.';
    if ([404,503].includes(error?.status)) return provider + ' is not configured on this server.';
    if (error?.status === 429) return 'Too many attempts. Wait before trying again.';
    return 'Could not reach ' + provider + '. Try again later.';
  }

  let awaitingProvider;
  function refreshProvider() {
    if (!awaitingProvider || doc.hidden || !host || state.path !== '/integrations' || dialog.open) return;
    const scope = awaitingProvider;
    awaitingProvider = null;
    if (scope === scopeKey() && state.user === api.context()?.user) loadPage(true);
  }

  async function connectProvider(provider) {
    const workspace = state.workspace.id;
    const routes = {github:'https://github.com/login/oauth/authorize', slack:'https://slack.com/oauth/v2/authorize',
      google_drive:'https://accounts.google.com/o/oauth2/v2/auth'};
    try {
      const result = await transport.request('/integrations/' + provider + '/connect?workspace_id=' + encodeURIComponent(workspace),
        {workspace, method:provider === 'slack' ? 'POST' : 'GET'});
      if (state.workspace?.id !== workspace || !['/sources','/integrations'].includes(state.path)) return;
      const url = new URL(result.authorize_url);
      if (url.origin + url.pathname !== routes[provider] || url.username || url.password || !url.searchParams.get('state'))
        throw new Error('Invalid authorization destination');
      clearWorkspaceReads(state.user,workspace);
      if (state.path === '/integrations') awaitingProvider = scopeKey();
      location.assign(url.href);
    } catch (error) {
      showMessage(providerError(({github:'GitHub',slack:'Slack',google_drive:'Google Drive'})[provider],error));
    }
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
      if (phone && lane !== 'file') {
        showDialog('Add source', '<div class="menu-list">' + v.button('Local file','source-file','FileText','plain') +
          Object.entries(connectorNames).map(([key,name]) => v.button(name,'source-type:' + key,'FolderOpen','plain')).join('') +
          v.button('GitHub','nav:/integrations','Github','plain') + '</div>');
        return;
      }
      form('Add source', 'Upload a file so Omnix can use it as context.', field('File', 'file', { type: 'file', required: true }), 'Upload', async values => {
        await upload(values.get('file'));
        loadPage();
      });
      return;
    }
    if (path === '/team') {
      form('Invite a member', `Invite someone to ${state.workspace.name}.`, field('Email address', 'email', { type: 'email', required: true, max: 320 }) + field('Role', 'role', { value: 'member', options: state.workspace.current_user_role === 'founder' ? roles : roles.slice(0,1) }), 'Send invitation', async values => {
        await request(resource('invites'), { method: 'POST', body: { email: values.get('email'), role: values.get('role') } });
        state.tab = 'Invitations';
        loadPage();
      });
      return;
    }
    if (path === '/conversations') {
      form(phone ? 'New channel' : 'New discussion', 'Start a conversation with your workspace.', field(phone ? 'Channel name' : 'Title', 'name', { required: true, max: 80 }) + field('Message', 'content', { type: 'textarea', required: true, max: 6000 }), phone ? 'Create channel' : 'Post discussion', async values => {
        const channel = await request(resource('channels'), { method: 'POST', body: { name: values.get('name').trim() } });
        try {
          await request(resource(`channels/${encodeURIComponent(channel.id)}/messages`), { method: 'POST', body: { content: values.get('content').trim(), mentions: mentionPayload(formMentions, values.get('content')), client_nonce: crypto.randomUUID() } });
        } catch (error) {
          const route = data.route('/conversations', channel.id);
          drafts.set(routeKey(route), values.get('content'));
          draftMentions.set(routeKey(route), new Map(formMentions));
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
      if (phone) fields += field('Status', 'status', {
        value: state.filter === 'Approved' ? 'accepted' : 'proposed', options: Object.entries(model.statusChoices),
      });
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
      if (phone && path === '/initiatives') fields += field('Target date','target_date',{type:'date',value:existing?.target_date || ''});
      if (path === '/initiatives' || existing) fields += field('Description', 'description', { type: 'textarea', value: existing?.description || '', max: 4000 });
    }
    const nonce = crypto.randomUUID();
    const title = existing ? 'Edit ' + model.action.slice(4) : model.action;
    form(title, description, fields, existing ? 'Save changes' : model.action.replace('New', 'Create'), async values => {
      const body = Object.fromEntries(Array.from(values, ([key, value]) => [key, String(value).trim() || null]));
      const priority = body.priority;
      delete body.priority;
      if (path === '/decisions') body.mentions = mentionPayload(formMentions, [body.description, body.decision_reason].join('\n'));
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
    const thread = state.threadRoot;
    const current = pageRequest;
    const scope = scopeKey();
    const content = state.draft.trim();
    const mentionKey = routeKey(state.route);
    const mentions = mentionPayload(draftMentions.get(mentionKey) || [], content);
    const { route, user, workspace } = state;
    state.busy = true;
    render();
    try {
      const links = [];
      for (const attachment of state.attachments) {
        const file = await upload(attachment);
        if (current !== pageRequest) return;
        if (file?.id) links.push({ entity_type: 'file', entity_id: file.id, label: (file.file_name || attachment.name).slice(0,160) });
      }
      const message = await request(resource(`channels/${encodeURIComponent(conversation)}/messages`), { method: 'POST', body: { content, mentions, ...(thread ? {parent_message_id:thread} : {}), context_links: links, client_nonce: crypto.randomUUID() } });
      draftMentions.delete(mentionKey);
      saveDraft('', route, user, workspace?.id);
      if (current !== pageRequest || scope !== scopeKey() || conversation !== state.channel?.id) return;
      if (phone && !thread) markChannelSeen(state.channel, [message]);
      state.messages.push(message);
      state.draft = '';
      state.attachments = [];
    } finally {
      if (current === pageRequest && scope === scopeKey() && conversation === state.channel?.id) {
        state.busy = false;
        render();
        const log = root.querySelector('.room-chat .transcript');
        if (log && !state.draft) log.scrollTop = log.scrollHeight;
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
    // Before a thread exists, a failed send can restore the prompt to the composer.
    // Only clear it on retry if the user has left that draft intact.
    const restored = !state.thread && state.draft === message && state.attachments.length === files.length &&
      files.every((file, i) => file === state.attachments[i]);
    if (!prompt || restored) {
      saveDraft(message);
      state.draft = '';
      state.attachments = [];
    }
    const assistant = { role: 'assistant', content: '', sources: [], created_at: new Date().toISOString() };
    let uploaded = prompt?.uploaded || [];
    activeStream = controller;
    state.streaming = true;
    state.chatError = '';
    lastPrompt = { message, files, uploaded };
    const stillHere = () => activeStream === controller && sendScope === scopeKey() && (state.path === initialPath || state.path === '/chat');
    if (!prompt || !state.messages.length) state.messages.push({ role: 'user', content: message, created_at: new Date().toISOString() });
    state.messages.push(assistant);
    render();
    let terminal = false;
    let frame;
    let structureChanged = true;
    function paintResponse() {
      frame = null;
      if (!stillHere()) return;
      // Keep the keyboard, selection and earlier messages intact during token bursts.
      const transcript = phone && !structureChanged && canvas.querySelector('.transcript');
      const answer = transcript && transcript.querySelector('.message:last-of-type .answer');
      structureChanged = false;
      if (!answer || state.messages.at(-1) !== assistant) {
        render();
        return;
      }
      const follow = transcript.scrollHeight - transcript.scrollTop - transcript.clientHeight < 60;
      answer.innerHTML = v.answerBody(assistant, state.messages.length - 1);
      if (follow) transcript.scrollTop = transcript.scrollHeight;
    }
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
            // A follow-up can be typed before init, and a stopped stream may never send done.
            saveDraft('', route, user, workspace.id);
            saveDraft(state.draft);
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
        if (event.type !== 'token') structureChanged = true;
        if (!frame) frame = requestAnimationFrame(paintResponse);
      });
      if (!terminal) throw new Error('The response ended early.');
      if (stillHere()) {
        saveDraft(state.draft);
        lastPrompt = null;
        clearWorkspaceReads();
        if (resume && state.thread) resume.savePage(user, workspace.id, state.route, {
          scope: sendScope, updated: Date.now(), data: null, view: { thread: state.thread, messages: state.messages },
        });
      }
    } catch (error) {
      if (stillHere()) {
        if (controller.signal.reason?.name === 'AbortError') {
          lastPrompt = null;
          showMessage('Response stopped.');
        } else state.chatError = 'Your message is saved. Try again when you’re back online.';
        if (!state.thread && !state.draft && !state.attachments.length) {
          state.draft = message;
          state.attachments = [...files];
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
    if (event.target.matches?.('textarea')) suggestMentions(event.target);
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
        case 'spark-open': await openSpark(); break;
        case 'mobile-back':
          if (mobileDepth > 0) history.back();
          else navigate(homeRoute, { replace: true });
          break;
        case 'drawer': await openDrawer(); break;
        case 'prompt':
          if (state.draft.trim()) break;
          state.draft = value;
          saveDraft(value);
          render();
          root.getElementById('draft')?.focus();
          break;
        case 'mobile-control':
          closeDialog();
          await openMobileControl();
          break;
        case 'mobile-control-inbox': await openMobileControl('/inbox'); break;
        case 'older-messages': await refreshChat(true); break;
        case 'workspace': switchWorkspace(value, !!target.closest('.workspace-switcher')); break;
        case 'workspace-expand': {
          const children = root.getElementById(target.getAttribute('aria-controls'));
          children.hidden = !children.hidden;
          target.setAttribute('aria-expanded', String(!children.hidden));
          if (!children.hidden) children.firstElementChild?.scrollIntoView({ block: 'nearest' });
          break;
        }
        case 'switch': switcher(); break;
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
          if (!phone && state.path === '/github') { switchGithubTab(value); break; }
          if (state.path === '/chat') state.sourceTab = value;
          else state.tab = value;
          if (state.path === '/github') state.filter = '';
          if (state.path === '/notifications') inboxData();
          if (!phone && state.path === '/conversations') {
            state.channels = data.array(pageData).filter(item => value !== 'Unread' || item.unread_count > 0 || (item.last_message_at && !item.last_read_at));
          }
          render();
          break;
        case 'layout': state.board = value === 'board'; render(); break;
        case 'filter': {
          if (!phone && state.path === '/github') {
            choices('Filter', state.tab === 'Issues' ? ['Any','Open','Closed'] : ['Any','Open','Draft','Merged','Closed'], 'filter-value:', target);
            break;
          }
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
        case 'filter-value': state.githubPage = 1; state.filter = value === 'Any' ? '' : value; closeDialog(); render(); break;
        case 'clear-filter': state.githubPage = 1; state.githubQuery = ''; state.filter = ''; state.period = ''; render(); break;
        case 'sort': choices('Sort', ['Default', 'Name A–Z', 'Status', 'Newest first'], 'sort-value:', target); break;
        case 'sort-value': state.githubPage = 1; state.sort = value === 'Default' ? '' : value; closeDialog(); render(); break;
        case 'period': choices('Time range', state.path === '/analytics' ? periods : ['Any time', ...periods], 'period-value:', target); break;
        case 'period-value':
          state.period = value === 'Any time' ? '' : value;
          closeDialog();
          if (state.path === '/analytics') { state.filter = ''; analyticsData(); }
          render();
          break;
        case 'activity-mode': state.tab = value; state.filter = ''; render(); break;
        case 'activity-bucket': state.filter = state.filter === value ? '' : value; render(); break;
        case 'decision-reset':
          state.query = '';
          state.sort = '';
          state.filter = '';
          render();
          break;
        case 'decision-channel':
          state.filter = value;
          render();
          root.getElementById('decision-feed').scrollTop = 0;
          break;
        case 'initiative-month':
          state.period = String(Number(state.period || 0) + Number(value)); state.query = ''; render(); break;
        case 'initiative-day': state.query = state.query === value ? '' : value; render(); break;
        case 'member': openMember(value); break;
        case 'source-file': await recordForm('/sources',null,'file'); break;
        case 'source-type': connectorForm(value); break;
        case 'source-edit': {
          const item = data.array(pageData).find(item => item.id === value);
          if (item?.connector_type) connectorForm(item.connector_type,item);
          break;
        }
        case 'connector': {
          if (value === 'retry') { clearWorkspaceReads(state.user,state.workspace.id); await loadPage(true); break; }
          const item = data.array(pageData).find(item => item.id === value);
          if (!item) break;
          const actions = [v.button('Retry connection','source-retry:' + value)];
          if (item.user_id === state.user) actions.push(v.button('Edit source','source-edit:' + value));
          if (item.config?.provider === 'google_drive') actions.push(v.button('Connect Google Drive','drive-connect'));
          showDialog(item.display_name,'<div class="stack">' + actions.join('') + '</div>',{description:item.status.replaceAll('_',' ')});
          break;
        }
        case 'source-retry':
          await request('/connectors/' + encodeURIComponent(value) + '/retry',{method:'POST'});
          closeDialog(); await loadPage(true); break;
        case 'drive-connect': closeDialog(); await connectProvider('google_drive'); break;
        case 'integration-refresh': clearWorkspaceReads(state.user,state.workspace.id); await loadPage(true); break;
        case 'slack-confirm': {
          const {team,channel,confirmation} = state.slack;
          const workspace = state.workspace.id;
          form('Connect Slack?', 'Use ' + channel + ' in ' + team + ' for ' + state.workspace.name + '? This replaces the current channel and sends task and decision updates without titles or message text.', '', 'Connect', async () => {
            if (workspace !== state.workspace?.id) return;
            await request('/integrations/slack/confirm?workspace_id=' + encodeURIComponent(workspace),{method:'POST',body:{confirmation}});
            await loadPage(true);
          });
          break;
        }
        case 'github-disconnect': {
          const workspace = state.workspace.id;
          form('Disconnect GitHub?', 'Hide the repository, pull requests and issues from this workspace and its subspaces.', '', 'Disconnect', async () => {
            if (workspace !== state.workspace?.id) return;
            await request(data.integration(workspace,'connection'),{method:'DELETE'});
            await loadPage(true);
          });
          break;
        }
        case 'slack-manage':
          form('Disconnect Slack?', 'Remove this channel from Omnix. To revoke the Slack app, remove it in Slack.', '', 'Disconnect', async () => {
            await request('/integrations/slack/connection?workspace_id=' + encodeURIComponent(state.workspace.id), {method:'DELETE'});
            await loadPage(true);
          });
          break;
        case 'mention-start': {
          const input = target.form.querySelector('#draft');
          const prefix = input.selectionStart && !/\s$/.test(input.value.slice(0,input.selectionStart)) ? ' @' : '@';
          if (input.value.length + prefix.length > input.maxLength) break;
          input.focus();
          input.setRangeText(prefix,input.selectionStart,input.selectionEnd,'end');
          input.dispatchEvent(new Event('input',{bubbles:true}));
          break;
        }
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
        case 'search-retry': requestSearch(); break;
        case 'search-more':
          if (searchCursor !== null && !searchPending) requestSearch(searchCursor);
          break;
        case 'search-query': {
          const query = root.getElementById('palette-query')?.value || '';
          navigate('/search', { focus: true });
          state.query = query;
          render(); requestSearch();
          break;
        }
        case 'evidence':
        case 'source':
          state.evidence = name === 'source' ? value : state.evidence ? '' : 'latest';
          state.sourceTab = 'Evidence';
          if (phone) {
            const sources = state.messages.flatMap(message => message.sources || []);
            const [message, source] = value.split(':').map(Number);
            const selected = state.messages[message]?.sources?.[source] || sources.at(-1);
            const link = v.safeURL(selected?.url);
            showDialog('Sources', selected ? `<div class="card stack"><h3>${v.escape(selected.title || 'Source')}</h3><p>${v.escape(selected.excerpt || selected.snippet || selected.quote || selected.content || '')}</p>${link ? `<a href="${v.escape(link)}" target="_blank" rel="noopener">Open source</a>` : ''}</div>` : '<p>No sources for this conversation yet.</p>');
            state.evidence = '';
          } else render();
          break;
        case 'chat-options': choices('Conversation options', ['Copy link', 'Archive conversation'], 'chat-action:', target); break;
        case 'chat-action':
          if (value === 'Copy link') { await navigator.clipboard.writeText(location.href); closeDialog(); showMessage('Link copied.'); }
          else if (state.thread) {
            await request('/conversations/' + encodeURIComponent(state.thread.id), { method: 'PATCH', body: { is_archived: true } });
            navigate('/history'); refreshSidebar();
          }
          break;
        case 'context': choices('Context', ['Workspace context', 'Web research', 'Synthesis'], 'context-value:', target); break;
        case 'model': choices('Answer mode', Object.keys(modes), 'context-value:', phone ? undefined : target); break;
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
        case 'github-link': linkGithubIssue(value); break;
        case 'github-page': {
          state.githubPage = Number(value);
          render();
          const results = root.getElementById('github-results');
          results.focus();
          results.scrollIntoView({block:'start'});
          break;
        }
        case 'github-open': {
          const repo = state.github?.repository_full_name;
          if (repo) window.open('https://github.com/' + repo + (state.tab === 'Issues' ? '/issues' : '/pulls'), '_blank', 'noopener');
          break;
        }
        case 'github-connect': await connectProvider('github'); break;
        case 'github-sync': {
          const workspace = state.workspace.id;
          const sync = async repository => {
            if (workspace !== state.workspace?.id) return;
            const result = await request(data.integration(workspace, 'sync') + '&state=all&repository=' + encodeURIComponent(repository), { method: 'POST' });
            if (workspace !== state.workspace?.id) return;
            showMessage('Synced ' + result.pull_requests + ' pull requests and ' + result.synced + ' issues.');
            if (state.path === '/github') await loadPage(true);
            else if (state.path === '/integrations') navigate('/github');
          };
          if (state.github?.repository_full_name) {
            await sync(state.github.repository_full_name);
            break;
          }
          const repositories = await transport.get(data.integration(workspace, 'repositories'), {workspace});
          if (state.workspace?.id !== workspace || state.path !== '/integrations') break;
          const options = data.array(repositories).map(repo => [repo.full_name + (repo.private ? ' (private)' : ''), repo.full_name]);
          if (!options.length) { showMessage('No repositories are available to sync.'); break; }
          form('Choose repository', 'Super workspace members can see pull request titles, authors and issue descriptions, even for private repositories. Disconnect GitHub to change repositories.',
            field('Repository', 'repository', { options: [['Choose a repository', ''], ...options], required: true }),
            'Connect repository', values => sync(values.get('repository')));
          break;
        }
        case 'slack-connect': await connectProvider('slack'); break;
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

  function fitDraft(field) {
    field.style.height = 'auto';
    field.style.height = field.scrollHeight + 'px';
    const prompts = canvas.querySelector('.prompt-list');
    if (prompts) prompts.hidden = !!field.value.trim();
  }

  // Only explicit selections in this workspace and draft can generate notifications.
  const draftMentions = new Map();
  const formMentions = new Map();
  let picker;

  function mentionsFor(input) {
    if (input.id !== 'draft') return formMentions;
    const key = routeKey(state.route);
    if (!draftMentions.has(key)) draftMentions.set(key, new Map());
    return draftMentions.get(key);
  }

  function mentionPayload(selection, text) {
    const labels = new Set(Array.from(text.matchAll(/(?:^|\s)@([\p{L}\p{N}_.-]+)/gu), match => match[1].replace(/[.]+$/, '')));
    for (const label of selection.keys()) if (!labels.has(label)) selection.delete(label);
    return [...new Set(selection.values())].map(user_id => ({ user_id }));
  }

  function closeMentions() {
    if (!picker) return;
    picker.list.remove();
    for (const attr of ['aria-controls','aria-activedescendant','aria-autocomplete']) picker.input.removeAttribute(attr);
    picker = null;
  }

  function positionMentions() {
    if (!picker) return;
    const {input, list} = picker;
    const box = input.getBoundingClientRect();
    const height = window.visualViewport?.height || innerHeight;
    const width = Math.min(350, innerWidth - 24);
    const above = box.top > height - box.bottom;
    const space = above ? box.top : height - box.bottom;
    list.style.width = width + 'px';
    list.style.maxHeight = Math.max(56, Math.min(260, space - 18)) + 'px';
    list.style.left = Math.max(12, Math.min(box.left, innerWidth - width - 12)) + 'px';
    list.style.top = (above ? Math.max(6,box.top - list.offsetHeight - 6) : box.bottom + 6) + 'px';
  }

  function chooseMention(index) {
    const {input, people, start, end} = picker;
    const person = people[index];
    if (!person || !input.isConnected || api.context()?.user !== state.user) return;
    const name = person.handle || person.full_name || person.email || '';
    const label = name.trim().replace(/^@/, '').split(/[\s@]/)[0].replace(/[^\p{L}\p{N}_.-]/gu, '')
      .replace(/^[_.-]+|[_.-]+$/g, '').slice(0,40) || person.avatar_label?.[0] || 'U';
    const replacement = '@' + label + ' ';
    if (input.value.length + replacement.length - (end-start) > input.maxLength) return showMessage('This mention exceeds the character limit.');
    closeMentions();
    input.focus({preventScroll:true});
    input.setRangeText(replacement, start, end, 'end');
    if (input.id !== 'draft' || state.path === '/conversations') mentionsFor(input).set(label, person.user_id);
    input.dispatchEvent(new Event('input', {bubbles:true}));
  }

  function highlightMention(index) {
    const {list,input} = picker;
    const choices = list.querySelectorAll('[role="option"]');
    if (!choices.length) return;
    picker.index = (index + choices.length) % choices.length;
    choices.forEach((el,i) => el.setAttribute('aria-selected', String(i === picker.index)));
    input.setAttribute('aria-activedescendant', choices[picker.index].id);
    choices[picker.index].scrollIntoView({block:'nearest'});
  }

  async function suggestMentions(input) {
    closeMentions();
    if (!state.workspace || !input.matches('textarea#draft, textarea[data-mentions]') || input.selectionStart !== input.selectionEnd) return;
    const end = input.selectionStart;
    const match = input.value.slice(0,end).match(/(?:^|\s)@([\p{L}\p{N}_.-]{0,40})$/u);
    if (!match || root.activeElement !== input) return;
    const query = match[1].toLowerCase();
    const list = doc.createElement('div');
    list.id = 'mention-options';
    list.setAttribute('role','listbox');
    list.setAttribute('aria-label','Teammates');
    list.textContent = 'Finding teammates…';
    const current = picker = {input,list,start:end-match[1].length-1,end,people:[],index:0};
    (input.closest('dialog') || root).append(list);
    input.setAttribute('aria-controls',list.id);
    input.setAttribute('aria-autocomplete','list');
    list.addEventListener('mousedown', event => event.preventDefault());
    list.addEventListener('click', event => {
      const option = event.target.closest('[role="option"]');
      if (option && current === picker) chooseMention(Number(option.dataset.index));
    });
    positionMentions();
    const scope = scopeKey();
    try {
      const people = data.array(await request(resource('members')));
      if (picker !== current || !input.isConnected || scope !== scopeKey() || api.context()?.user !== state.user) return;
      current.people = people.filter(person => person.user_id && (!query || [person.full_name,person.handle,person.email,person.operational_label]
        .some(value => value && value.toLowerCase().includes(query))));
      list.innerHTML = current.people.map((person,i) => {
        const name = person.full_name || person.handle || person.email || 'Workspace member';
        const detail = person.handle ? '@' + person.handle.replace(/^@/,'') : person.email;
        return '<div role="option" id="teammate-' + i + '" data-index="' + i + '">' + v.authorPhoto(name, person.avatar_url) +
          '<span><strong>' + v.escape(name) + '</strong><small>' + v.escape(detail || person.operational_label) + '</small></span></div>';
      }).join('') || '<span role="status">No matching teammates</span>';
      highlightMention(0);
    } catch {
      if (picker === current) list.textContent = 'Could not load teammates. Type @ to retry.';
    }
    positionMentions();
  }

  function input(event) {
    const target = event.target;
    if (target.id === 'github-query') {
      state.githubQuery = target.value;
      state.githubPage = 1;
      root.getElementById('github-results').innerHTML = v.githubResults(state, data.records('/github', data.array(pageData), state));
      return;
    }
    if (target.matches?.('textarea#draft, textarea[data-mentions]')) {
      const selection = target.id === 'draft' ? draftMentions.get(routeKey(state.route)) : formMentions;
      if (selection?.size) {
        const text = target.id === 'draft' ? target.value : Array.from(target.form.querySelectorAll('[data-mentions]'), el => el.value).join('\n');
        mentionPayload(selection, text);
      }
      suggestMentions(target);
    }
    if (target.id === 'draft') {
      state.draft = target.value;
      if (phone) fitDraft(target);
      saveDraft(state.draft);
      const send = target.form.querySelector('button[type="submit"]');
      if (send) send.disabled = !state.draft.trim() || state.busy;
    }
    if (target.id === 'channel-query') {
      state.query = target.value;
      const list = root.getElementById('channel-list');
      list.innerHTML = v.channelList(state);
      list.scrollTop = 0;
    }
    if (target.id === 'decision-query') {
      state.query = target.value;
      const feed = root.getElementById('decision-feed');
      feed.innerHTML = v.decisionFeed(state, data.records('/decisions', data.array(pageData), state));
      feed.scrollTop = 0;
    }
    if (target.id === 'search') { state.query = target.value; requestSearch(); }
    if (target.id === 'workspace-query') paintWorkspaces();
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
    const mod = event.metaKey || event.ctrlKey;
    if (mod && event.key.toLowerCase() === 'k') {
      event.preventDefault(); event.stopImmediatePropagation(); quickSwitcher(); return;
    }
    if (mod && event.key.toLowerCase() === 'n' && event.shiftKey) {
      event.preventDefault(); event.stopImmediatePropagation(); navigate('/chat'); return;
    }
    const active = root.activeElement;
    if (picker && active === picker.input && !event.isComposing) {
      if (['Escape','ArrowDown','ArrowUp','Enter'].includes(event.key)) {
        event.preventDefault();
        if (event.key === 'Escape') closeMentions();
        else if (event.key === 'Enter' && picker.people.length) chooseMention(picker.index);
        else if (event.key === 'Enter') closeMentions();
        else highlightMention(picker.index + (event.key === 'ArrowDown' ? 1 : -1));
        return;
      }
      if (['ArrowLeft','ArrowRight','Home','End'].includes(event.key)) closeMentions();
    }
    if ((!phone || mod) && active?.id === 'draft' && event.key === 'Enter' && !event.shiftKey && !event.isComposing) {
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

  function recoverWorkspace() {
    const account = api.context();
    if (account && account.user === session?.user) bootstrap(account);
    else checkSession();
  }

  function checkSession() {
    if (phone && location.pathname === '/login') {
      if (session && transport.sessionUser() !== session.user) resume?.clear(session.user);
      if (!doc.documentElement.hasAttribute('data-on-phone-auth')) installAuth();
      stopWatchingSignIn?.();
      return;
    }
    const context = api.context();
    const sparkAccount = sparkContext(context);
    if (sparkUser && sparkAccount?.user !== sparkUser) lockSpark();
    if (sparkAvailable !== !!sparkAccount) render();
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
      if (session && session.user !== context.user) {
        resume?.clear(session.user);
        location.reload();
        return;
      }
      const initial = asRoute(location.href) || homeRoute;
      state.route = initial;
      const pathname = initial.split('?')[0];
      state.path = githubTabs[pathname] ? '/github' : pathname;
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
    // The native bridge reads the active session. Optional profile metadata can arrive later.
    location.assign(controlUrl + path);
  }

  function registerShortcuts() {
    window.omnixControlProfile = user => {
      if (!state.profile || state.user !== user || api.context()?.user !== user) return null;
      if (confirmedProfileUser !== user && !phone) return null;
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
    // A phone can start on /login and reach chat via client-side navigation.
    // Keep session detection alive even when no workspace can mount yet.
    if (!phone && !asRoute(location.href) && location.pathname !== '/onboarding') return;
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
    const chatTimer = phone ? setInterval(() => refreshChat(), 10000) : null;
    window.addEventListener('pagehide', event => {
      if (sparkUser) lockSpark();
      if (event.persisted) return;
      clearInterval(watchdog);
      clearInterval(chatTimer);
    });
    window.addEventListener('pageshow', event => {
      if (event.persisted) checkSession();
    });
    window.addEventListener('popstate', () => {
      if (!host) return;
      if (phone) mobileDepth = history.state?.omnixMobileDepth || 0;
      else checkSession();
      navigate(location.href, { replace: true });
    });
    window.addEventListener('storage', checkSession);
    window.addEventListener('omnix-auth-change', checkSession);
    window.addEventListener('keydown', keyboard, true);
    window.visualViewport?.addEventListener('resize', positionMentions);
    window.addEventListener('offline', () => { online = false; render(); });
    window.addEventListener('online', () => {
      online = true;
      if (retryOnReconnect || (phone && session && !bootstrapError)) recoverWorkspace();
      else loadPage();
    });
    window.addEventListener('focus', refreshProvider);
    if (!resume) doc.addEventListener('visibilitychange', refreshProvider);
    if (resume) doc.addEventListener('visibilitychange', () => {
      if (!doc.hidden && online && retryOnReconnect) return recoverWorkspace();
      if (state.path === '/dashboard' || (state.path === '/chat' && !state.thread) || state.path === '/more') return;
      if (!doc.hidden && host && api.context()?.user === state.user && !state.streaming && !state.busy) loadPage();
    });
    appearance.addEventListener('change', () => { if (host) applyTheme(); });
    reduced.addEventListener('change', () => { if (host) applyTheme(); });
  }

  warmStartup();
  if (doc.readyState === 'loading') doc.addEventListener('DOMContentLoaded', start, { once: true });
  else start();
}
