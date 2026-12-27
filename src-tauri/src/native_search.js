function nativeSearch({ doc, element, button, link, api, workspaceName, desktop }) {
  const groups = {
    conversation: 'Conversations', task: 'Tasks', decision: 'Decisions',
    initiative: 'Initiatives', file: 'Files', document: 'Documents', source: 'Sources',
    member: 'People', mention: 'Mentions', workspace: 'Workspaces', automation: 'Automations',
    activity: 'Activity', job: 'Jobs',
  };
  const dialog = element('dialog', 'on-search-dialog');
  dialog.dataset.omnixNative = '';
  dialog.setAttribute('aria-labelledby', 'on-search-title');
  const header = element('header');
  const title = element('h2', '', 'Search');
  title.id = 'on-search-title';
  header.append(title, button('Close', () => close()));
  const scope = element('p', 'on-search-scope');
  const input = element('input', 'on-search-input');
  input.type = 'search';
  input.placeholder = 'Search this workspace';
  input.setAttribute('aria-label', 'Search this workspace');
  input.maxLength = 120;
  const filters = element(desktop ? 'div' : 'details', 'on-search-filters');
  if (!desktop) filters.append(element('summary', '', 'Filters'));
  const filterFields = element('div');
  const kind = select('Type', [['', 'All types'], ...Object.entries(groups)], filterFields);
  const period = select(desktop ? 'Time' : 'Updated', [['', 'Any time'], ['7', 'Past 7 days'], ['30', 'Past 30 days']], filterFields);
  const clear = button('Clear filters', () => {
    kind.value = period.value = '';
    rememberSearch();
    render();
  });
  filterFields.append(clear);
  filters.append(filterFields);
  const tabs = element('div', 'on-search-tabs');
  if (desktop) {
    tabs.setAttribute('role', 'group');
    tabs.setAttribute('aria-label', 'Result type');
    for (const [type, label] of [['', 'All results'], ['conversation', 'Discussions'], ['decision', 'Decisions'], ['task', 'Tasks'], ['source', 'Sources']]) {
      const tab = button(label, () => {
        kind.value = type;
        rememberSearch();
        render();
      });
      tab.dataset.type = type;
      tabs.append(tab);
    }
  }
  const status = element('p', 'on-search-status');
  status.setAttribute('role', 'status');
  const results = element('ul', 'on-search-results');
  const more = button('Load more results', () => search(cursor), 'on-settings-action');
  const retry = button('Retry search', () => resetResults(), 'on-settings-action');
  dialog.append(header, scope, input, ...(desktop ? [tabs] : []), filters, status, results, more, retry);
  let timer;
  let request;
  let workspace;
  let cursor = null;
  let matches = [];
  let failure = '';
  let requestMarker;
  let restoredInitialSearch = false;
  let origin;
  let searchPage;

  function select(label, options, parent) {
    const control = element('select');
    control.setAttribute('aria-label', label);
    const row = element('label', '', label);
    for (const [value, text] of options) {
      const option = element('option', '', text);
      option.value = value;
      control.append(option);
    }
    control.addEventListener('change', () => {
      rememberSearch();
      render();
    });
    row.append(control);
    parent.append(row);
    return control;
  }

  function close(preserveHistory = false) {
    if (!dialog.open) return;
    clearTimeout(timer);
    request?.abort();
    request = undefined;
    dialog.close();
    doc.dispatchEvent(new Event('omnix:native-search-changed'));
    if (!preserveHistory && origin?.isConnected) origin.focus();
    if (!preserveHistory && requestMarker && history.state?.onSearch === requestMarker) history.back();
  }

  dialog.addEventListener('cancel', event => {
    event.preventDefault();
    close();
  });
  dialog.addEventListener('keydown', event => {
    if (desktop && event.key === 'Escape') {
      event.preventDefault();
      close();
    }
  });
  window.addEventListener('popstate', () => {
    if (requestMarker && history.state?.onSearch === requestMarker && !dialog.open) {
      if (doc.querySelector('.omnix-auth-shell')) open(undefined, true);
    } else if (dialog.open) close(true);
  });
  input.addEventListener('input', () => {
    rememberSearch();
    resetResults();
  });

  function rememberSearch() {
    if (!requestMarker || history.state?.onSearch !== requestMarker || !workspace) return;
    history.replaceState({ ...history.state, onSearchContext: {
      user: workspace.user, workspace: workspace.workspace, query: input.value, kind: kind.value, period: period.value,
    } }, '');
  }

  function resetResults() {
    request?.abort();
    request = undefined;
    clearTimeout(timer);
    matches = [];
    cursor = null;
    failure = '';
    if (workspace?.workspace && input.value.trim()) timer = setTimeout(() => search(0), 220);
    render(workspace?.workspace && !!input.value.trim());
  }

  function render(waiting = !!request) {
    const after = Date.now() - Number(period.value) * 86400000;
    const filtered = matches.filter(item =>
      (!kind.value || item.type === kind.value || (kind.value === 'source' && ['file', 'document'].includes(item.type))) &&
      (!period.value || Date.parse(item.updated_at || item.created_at) >= after));
    for (const tab of tabs.children) tab.setAttribute('aria-pressed', String(tab.dataset.type === kind.value));
    if (desktop) clear.hidden = !kind.value && !period.value;
    results.replaceChildren();
    const query = input.value.trim();
    const pattern = query && new RegExp('(' + query.replace(/[.*+?^${}()|[\]\\]/g, '\\$&') + ')', 'iu');
    for (const item of filtered) {
      let destination;
      try { destination = new URL(item.url, location.origin); } catch { continue; }
      if (destination.origin !== location.origin || !item.title) continue;
      const row = element('li');
      const target = link(item.title, destination.pathname + destination.search + destination.hash);
      target.prepend(element('small', '', groups[item.type] || 'Workspace result'));
      const text = item.preview || item.context;
      if (text) {
        const preview = element('span');
        const parts = pattern ? String(text).split(pattern) : [text];
        parts.forEach((part, index) => preview.append(index % 2 ? element('mark', '', part) : part));
        target.append(preview);
      }
      target.addEventListener('click', event => {
        if (event.metaKey || event.ctrlKey || event.shiftKey || event.altKey) return;
        close(true);
      });
      row.append(target);
      results.append(row);
    }

    more.hidden = cursor === null || waiting;
    retry.hidden = !failure;
    status.textContent = failure || (waiting ? 'Searching…' :
      !workspace?.workspace ? 'Choose a workspace to search.' :
      !input.value.trim() ? 'Enter a word or phrase.' :
      !results.children.length ? (cursor === null ? 'No matching results.' : 'No matches on the pages loaded so far.') :
      results.children.length + (results.children.length === 1 ? ' result' : ' results'));
  }

  async function search(offset) {
    if (!dialog.open || !workspace?.workspace || !api.sameScope(workspace)) return;
    const pending = new AbortController();
    request = pending;
    failure = '';
    render();
    const params = new URLSearchParams({ q: input.value.trim(), limit: '25', cursor: String(offset) });
    try {
      const data = await api.get('/workspaces/' + workspace.workspace + '/search?' + params, { signal: pending.signal });
      if (request !== pending || !api.sameScope(workspace)) return;
      const legacyGroups = Object.keys(groups).map(type => ({ activity: 'activity', member: 'members' })[type] || type + 's');
      const records = data.items ?? legacyGroups.flatMap(group => data[group] || []);
      matches = [...new Map([...matches, ...records].map(item => [item.type + ':' + item.id, item])).values()];
      const next = data.pagination?.next_cursor;
      cursor = Number.isInteger(next) && next > offset ? next : null;
    } catch (error) {
      if (request !== pending) return;
      failure = error.status === 401 ? 'Your session expired. Sign in again to search.' :
        error.status === 403 || error.status === 404 ? 'You no longer have access to this workspace.' :
        'Search is unavailable. Check your connection and try again.';
    } finally {
      if (request === pending) {
        request = undefined;
        render();
      }
    }
  }

  function open(query, fromHistory = false) {
    const main = desktop && doc.querySelector('.omnix-auth-shell #main-content');
    if (!dialog.isConnected || (main && dialog.parentElement !== main)) (main || doc.body).append(dialog);
    const current = api.context();
    if (!current || workspace?.user !== current.user || workspace?.workspace !== current.workspace) {
      input.value = '';
      kind.value = period.value = '';
    }
    workspace = current;
    searchPage = location.pathname + location.search;
    title.textContent = desktop ? 'Search ' + workspaceName() : 'Search';
    scope.textContent = desktop ? 'Find discussions, records, and source material in this workspace.' : workspaceName();
    if (!dialog.open) {
      origin = doc.activeElement;
      if (!fromHistory) {
        requestMarker = Date.now();
        history.pushState({ ...history.state, onSearch: requestMarker }, '');
      }
      if (main) dialog.show();
      else dialog.showModal();
      doc.dispatchEvent(new Event('omnix:native-search-changed'));
    }
    if (fromHistory) {
      const saved = history.state?.onSearchContext;
      if (saved && current && saved.user === current.user && saved.workspace === current.workspace) {
        input.value = saved.query;
        kind.value = saved.kind;
        period.value = saved.period;
      }
    }
    if (query) input.value = query;
    rememberSearch();
    resetResults();
    input.focus();
  }

  function sync(shell) {
    if (shell && !restoredInitialSearch) {
      restoredInitialSearch = true;
      if (!requestMarker && history.state?.onSearch) {
        requestMarker = history.state.onSearch;
        const saved = history.state.onSearchContext;
        const session = api.context();
        if (session && saved?.user === session.user && saved.workspace === session.workspace) open(undefined, true);
      }
    }
    if (dialog.open && (!shell || (desktop && searchPage !== location.pathname + location.search) ||
      (workspace && !api.sameScope(workspace)))) {
      request?.abort();
      matches = [];
      results.replaceChildren();
      close(!!shell && desktop && searchPage !== location.pathname + location.search);
    }
  }

  return { open, sync, isOpen: () => dialog.open };
}
