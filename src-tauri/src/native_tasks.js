function nativeTasks({ doc, element, button, link, api, desktop }) {
  const phases = [
    ['idea', 'Idea'], ['planned', 'Planned'], ['active', 'Active'], ['review', 'Review'], ['complete', 'Complete'],
  ];
  const names = Object.fromEntries(phases);
  let records;
  let scope;
  let view;
  let main;
  let request;
  let error;
  let scrollTop = 0;
  let status = '';
  let order = 'priority';
  let layout = 'List';
  let tab = 'all';

  function select(label, selected, options, update) {
    const row = element('label', '', label);
    const control = element('select');
    control.setAttribute('aria-label', label);
    for (const [value, title] of options) {
      const option = element('option', '', title);
      option.value = value;
      control.append(option);
    }
    control.value = selected;
    control.addEventListener('change', () => {
      update(control.value);
      rememberView();
      renderRows();
    });
    row.append(control);
    return row;
  }

  function displayDate(value) {
    if (!value) return 'No due date';
    const [year, month, date] = value.slice(0, 10).split('-').map(Number);
    const day = new Date(value.slice(0, 10) + 'T12:00:00');
    const valid = !Number.isNaN(day.getTime()) && day.getFullYear() === year &&
      day.getMonth() + 1 === month && day.getDate() === date;
    return valid ? day.toLocaleDateString() : 'No due date';
  }

  function taskName(task) {
    const node = link(task.title, '/tasks?id=' + encodeURIComponent(task.id));
    node.addEventListener('click', () => {
      scrollTop = view.scrollTop;
      rememberView();
    });
    return node;
  }

  function record(task) {
    const item = element('article', 'on-task-card');
    item.append(taskName(task), element('p', '', task.owner_name || (task.owner_user_id ? 'Workspace member' : 'Unassigned')),
      element('time', '', displayDate(task.due_date)));
    return item;
  }

  function field(tag, className, label, value) {
    const cell = element(tag, className);
    cell.setAttribute('role', 'cell');
    cell.append(element('span', 'on-visually-hidden on-task-field-label', label + ': '), element('span', '', value));
    return cell;
  }

  function renderRows() {
    const results = view.querySelector('.on-task-results');
    results.replaceChildren();
    for (const control of view.querySelectorAll('[data-on-task-layout]')) {
      control.setAttribute('aria-pressed', String(control.textContent === layout));
    }
    if (error) {
      const notice = element('p', '', error);
      notice.setAttribute('role', 'alert');
      results.append(notice, button('Retry', load, 'on-settings-action'));
      return;
    }
    if (!records) {
      const loading = element('p', '', 'Loading tasks…');
      loading.setAttribute('role', 'status');
      results.append(loading);
      return;
    }

    const displayed = records.filter(task => (!status || task.status === status) &&
      (tab !== 'mine' || task.owner_user_id === scope.user) &&
      (tab !== 'completed' || task.status === 'complete'));
    if (order === 'title') displayed.sort((a, b) => a.title.localeCompare(b.title));
    if (order === 'due') displayed.sort((a, b) => (a.due_date || '9999').localeCompare(b.due_date || '9999'));
    if (order === 'updated') displayed.sort((a, b) => (b.updated_at || '').localeCompare(a.updated_at || ''));
    if (!displayed.length) {
      results.append(element('p', '', records.length ? 'No tasks match this filter.' : 'No tasks in this workspace yet.'));
      return;
    }
    if (layout === 'Board') {
      const board = element('div', 'on-task-board');
      const byPhase = new Map(phases.map(([key]) => [key, []]));
      const other = [];
      for (const task of displayed) {
        const rows = byPhase.get(task.status) ?? other;
        rows.push(task);
      }
      function appendLane(label, rows) {
        const lane = element('section', 'on-task-lane');
        lane.append(element('h2', '', label + ' · ' + rows.length));
        if (rows.length) lane.append(...rows.map(record));
        else lane.append(element('p', '', 'No tasks'));
        board.append(lane);
      }
      for (const [key, label] of phases) {
        if (!status || status === key) appendLane(label, byPhase.get(key));
      }
      if (other.length) appendLane('Other', other);
      results.append(board);
      return;
    }
    const list = element('div', 'on-task-list');
    list.setAttribute('role', 'table');
    list.setAttribute('aria-label', 'Tasks');
    const headings = element('div', 'on-task-columns on-task-headings');
    headings.setAttribute('role', 'row');
    const columns = [
      ['task', 'Task'], ['status', 'Status'], ['owner', desktop ? 'Assignee' : 'Owner'], ['due', 'Due date'],
    ];
    for (const [key, label] of columns) {
      const heading = element('span', '', label);
      heading.id = 'on-task-heading-' + key;
      heading.setAttribute('role', 'columnheader');
      headings.append(heading);
    }
    list.append(headings);
    for (const task of displayed) {
      const row = element('article', 'on-task-columns');
      row.setAttribute('role', 'row');
      const name = element('span', 'on-task-name');
      name.setAttribute('role', 'cell');
      name.append(element('span', 'on-visually-hidden on-task-field-label', 'Task: '), taskName(task));
      row.append(name,
        field('span', 'on-task-status', 'Status', names[task.status] || task.status),
        field('span', 'on-task-owner', desktop ? 'Assignee' : 'Owner',
          task.owner_name || (task.owner_user_id ? 'Workspace member' : 'Unassigned')),
        field('time', '', 'Due date', displayDate(task.due_date)));
      list.append(row);
    }
    results.append(list);
  }

  function mount() {
    view = element('section', 'on-task-view');
    view.dataset.omnixNative = '';
    view.setAttribute('aria-label', 'Tasks');
    const heading = element('header');
    const create = link('New task', '/tasks?create=task', 'on-settings-action');
    const title = element('div');
    title.append(element('h1', '', 'Tasks'));
    if (desktop) title.append(element('p', '', 'Track action items, owners, and deadlines.'));
    heading.append(title, create);
    const toolbar = element('div', 'on-task-toolbar');
    const modes = element('div', 'on-task-modes');
    for (const mode of ['List', 'Board']) {
      const control = button(mode, () => {
        layout = mode;
        rememberView();
        renderRows();
      });
      control.dataset.onTaskLayout = '';
      modes.append(control);
    }
    toolbar.append(modes, select('Status', status, [['', 'All statuses'], ...phases], value => { status = value; }),
      select('Sort', order, [['priority', 'Workspace order'], ['title', 'Title'], ['due', 'Due date'], ['updated', 'Recently updated']], value => { order = value; }));
    view.append(heading);
    if (desktop) {
      const tabs = element('div', 'on-search-tabs on-task-tabs');
      tabs.setAttribute('role', 'group');
      tabs.setAttribute('aria-label', 'Task views');
      for (const [value, label] of [['all', 'All tasks'], ['mine', 'Assigned to me'], ['completed', 'Completed']]) {
        const control = button(label, () => {
          tab = value;
          for (const item of tabs.children) item.setAttribute('aria-pressed', String(item === control));
          rememberView();
          renderRows();
        });
        control.setAttribute('aria-pressed', String(value === tab));
        tabs.append(control);
      }
      view.append(tabs);
    }
    view.append(toolbar, element('div', 'on-task-results'));
    main.append(view);
    main.dataset.onTasksActive = '';
    renderRows();
    view.scrollTop = scrollTop;
  }

  async function load() {
    if (request) request.abort();
    const pending = new AbortController();
    request = pending;
    error = '';
    renderRows();
    try {
      const items = await api.get('/workspaces/' + scope.workspace + '/tasks', { signal: pending.signal });
      if (request !== pending || !api.sameScope(scope)) return;
      records = Array.isArray(items) ? items : [];
    } catch (failure) {
      if (request !== pending) return;
      records = undefined;
      error = failure.status === 401 ? 'Your session expired. Sign in again to see tasks.' :
        failure.status === 403 || failure.status === 404 ? 'You do not have access to these tasks.' :
        'Tasks are unavailable. Check your connection and try again.';
    } finally {
      if (request === pending) {
        request = undefined;
        renderRows();
        view.scrollTop = scrollTop;
      }
    }
  }

  function viewStorageKey() {
    return 'omnix.app.tasks.' + scope.user + '.' + scope.workspace;
  }

  function rememberView() {
    try {
      sessionStorage.setItem(viewStorageKey(), JSON.stringify({ status, order, layout, scrollTop, tab }));
    } catch { /* The current window retains its view. */ }
  }

  function restoreView() {
    try {
      const saved = JSON.parse(sessionStorage.getItem(viewStorageKey()));
      status = names[saved?.status] ? saved.status : '';
      order = ['title', 'due', 'updated'].includes(saved?.order) ? saved.order : 'priority';
      layout = saved?.layout === 'Board' ? 'Board' : 'List';
      tab = desktop && ['mine', 'completed'].includes(saved?.tab) ? saved.tab : 'all';
      scrollTop = Number.isFinite(saved?.scrollTop) ? saved.scrollTop : 0;
    } catch { /* Default to the current filter and sort. */ }
  }

  function unmount() {
    if (!view) return;
    request?.abort();
    request = undefined;
    main.removeAttribute('data-on-tasks-active');
    view.remove();
    view = undefined;
  }

  return function sync(container, path) {
    const params = new URLSearchParams(location.search);
    if (!container || path !== '/tasks' || params.has('id') || params.has('create')) {
      unmount();
      return;
    }
    const current = api.context();
    if (!current?.workspace) {
      unmount();
      return;
    }
    if (scope?.user !== current.user || scope?.workspace !== current.workspace) {
      unmount();
      records = undefined;
      scope = current;
      status = '';
      order = 'priority';
      layout = 'List';
      tab = 'all';
      scrollTop = 0;
      restoreView();
    }
    if (view?.isConnected && main === container) return;
    unmount();
    main = container;
    error = '';
    mount();
    load();
  };
}
