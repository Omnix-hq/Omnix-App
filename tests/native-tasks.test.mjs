import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import vm from 'node:vm';

const source = readFileSync(new URL('../src-tauri/src/native_tasks.js', import.meta.url), 'utf8');
const nativeTasks = vm.runInNewContext('(' + source.trim() + ')', {
  location: { search: '' },
  sessionStorage: { getItem: () => null, setItem() {} },
  URLSearchParams,
  AbortController,
});

function makeElement(tag, className = '', text = '') {
  const element = {
    tag,
    className,
    textContent: text,
    children: [],
    dataset: {},
    value: '',
    isConnected: false,
    append(...nodes) { element.children.push(...nodes); },
    replaceChildren(...nodes) { element.children = nodes; },
    setAttribute(name, value) { element[name] = value; },
    removeAttribute() {},
    remove() {},
    addEventListener(type, listener) { element['on' + type] = listener; },
    querySelector() {
      element.results ??= makeElement('div');
      return element.results;
    },
    querySelectorAll(selector) {
      return selector === '[data-on-task-layout]'
        ? descendants(element).filter(node => 'onTaskLayout' in node.dataset) : [];
    },
  };
  return element;
}

function descendants(node) {
  return node.children.flatMap(child => [child, ...descendants(child)]);
}

async function renderTasks(tasks) {
  const sync = nativeTasks({
    doc: {},
    element: makeElement,
    button: (label, click) => Object.assign(makeElement('button', '', label), { click }),
    link: (label, href) => Object.assign(makeElement('a', '', label), { href }),
    api: {
      context: () => ({ user: 'u1', workspace: 'w1' }),
      sameScope: () => true,
      get: async () => tasks,
    },
    desktop: false,
  });
  const main = makeElement('main');
  sync(main, '/tasks');
  await new Promise(resolve => setImmediate(resolve));
  return main.children[0];
}

async function dueDateLabels(dueDates) {
  const tasks = dueDates.map((due_date, index) => ({
    id: 't' + index,
    title: 'Task ' + index,
    owner_name: 'Owner',
    status: 'active',
    due_date,
  }));
  const view = await renderTasks(tasks);
  const labels = [];
  const walk = node => {
    if (node.tag === 'time') labels.push(node.children.at(-1).textContent);
    node.children.forEach(walk);
  };
  walk(view.results);
  return labels;
}

test('impossible due dates show the no due date fallback', async () => {
  const labels = await dueDateLabels(['2026-02-30', '2025-02-29', '2026-04-31', null]);
  assert.deepEqual(labels, ['No due date', 'No due date', 'No due date', 'No due date']);
});

test('valid leap day and timestamp prefix display that calendar day', async () => {
  const expected = new Date('2024-02-29T12:00:00').toLocaleDateString();
  const labels = await dueDateLabels(['2024-02-29', '2024-02-29T23:59:59Z']);
  assert.deepEqual(labels, [expected, expected]);
});

test('Board shows one filter message and restores the task when the filter clears', async () => {
  const view = await renderTasks([{ id: 't1', title: 'Draft', status: 'active' }]);
  const board = descendants(view).find(node => node.textContent === 'Board');
  const status = descendants(view).find(node => node['aria-label'] === 'Status');
  board.click();
  status.value = 'complete';
  status.onchange();
  assert.deepEqual(view.results.children.map(node => node.textContent), ['No tasks match this filter.']);

  status.value = '';
  status.onchange();
  assert.equal(board['aria-pressed'], 'true');
  assert.equal(view.results.children[0].className, 'on-task-board');
  const cards = descendants(view.results).filter(node => node.className === 'on-task-card');
  assert.deepEqual(cards.map(card => card.children[0].textContent), ['Draft']);
});

test('blocked session storage opens another workspace with default layout', async () => {
  const store = new Map();
  let blocked = false;
  let current = { user: 'u1', workspace: 'wA' };
  const storage = {
    getItem(key) {
      if (blocked) throw new Error('storage blocked');
      return store.get(key) ?? null;
    },
    setItem(key, value) {
      if (blocked) throw new Error('storage blocked');
      store.set(key, value);
    },
  };
  const context = vm.createContext({
    location: { search: '' },
    sessionStorage: storage,
    URLSearchParams,
    AbortController,
  });
  const sync = vm.runInContext('(' + source.trim() + ')', context)({
    doc: {},
    element: makeElement,
    button: (label, click) => Object.assign(makeElement('button', '', label), { click }),
    link: (label) => makeElement('a', '', label),
    api: {
      context: () => current,
      sameScope: () => true,
      get: async () => [{ id: 't1', title: 'Draft', status: 'active' }],
    },
    desktop: false,
  });
  const flush = () => new Promise(resolve => setImmediate(resolve));

  const mainA = makeElement('main');
  sync(mainA, '/tasks');
  await flush();
  const viewA = mainA.children[0];
  descendants(viewA).find(node => node.textContent === 'Board').click();
  const statusA = descendants(viewA).find(node => node['aria-label'] === 'Status');
  statusA.value = 'active';
  statusA.onchange();
  const sortA = descendants(viewA).find(node => node['aria-label'] === 'Sort');
  sortA.value = 'title';
  sortA.onchange();

  blocked = true;
  current = { user: 'u1', workspace: 'wB' };
  const mainB = makeElement('main');
  sync(mainB, '/tasks');
  await flush();
  const viewB = mainB.children[0];
  const board = descendants(viewB).find(node => node.textContent === 'Board');
  assert.equal(board['aria-pressed'], 'false');
  const listB = descendants(viewB).find(node => node.textContent === 'List');
  assert.equal(listB['aria-pressed'], 'true');
  const statusB = descendants(viewB).find(node => node['aria-label'] === 'Status');
  assert.equal(statusB.value, '');
  const sortB = descendants(viewB).find(node => node['aria-label'] === 'Sort');
  assert.equal(sortB.value, 'priority');
});

function workspaceHarness(storage, state, tasks = [{ id: 't1', title: 'Draft', status: 'active' }]) {
  const calls = [];
  const context = vm.createContext({
    location: { search: '' },
    sessionStorage: storage,
    URLSearchParams,
    AbortController,
  });
  const sync = vm.runInContext('(' + source.trim() + ')', context)({
    doc: {},
    element: makeElement,
    button: (label, click) => Object.assign(makeElement('button', '', label), { click }),
    link: (label) => makeElement('a', '', label),
    api: {
      context: () => state.current,
      sameScope: () => true,
      get: async path => { calls.push(path); return tasks; },
    },
    desktop: false,
  });
  return { sync, calls };
}

test('readable storage restores the saved view of the current workspace', async () => {
  const store = new Map([
    ['omnix.app.tasks.u1.wA', JSON.stringify({ layout: 'List', order: 'due' })],
    ['omnix.app.tasks.u1.wB', JSON.stringify({ layout: 'Board', order: 'title' })],
  ]);
  const storage = {
    getItem: key => store.get(key) ?? null,
    setItem: (key, value) => store.set(key, value),
  };
  const state = { current: { user: 'u1', workspace: 'wA' } };
  const { sync } = workspaceHarness(storage, state);
  const flush = () => new Promise(resolve => setImmediate(resolve));

  const mainA = makeElement('main');
  sync(mainA, '/tasks');
  await flush();
  const boardA = descendants(mainA.children[0]).find(node => node.textContent === 'Board');
  assert.equal(boardA['aria-pressed'], 'false');

  state.current = { user: 'u1', workspace: 'wB' };
  const mainB = makeElement('main');
  sync(mainB, '/tasks');
  await flush();
  const boardB = descendants(mainB.children[0]).find(node => node.textContent === 'Board');
  assert.equal(boardB['aria-pressed'], 'true');
  const sortB = descendants(mainB.children[0]).find(node => node['aria-label'] === 'Sort');
  assert.equal(sortB.value, 'title');
});

test('blocked session storage keeps filter, sort and layout working and scopes task requests', async () => {
  const blockedStorage = {
    getItem() { throw new Error('storage blocked'); },
    setItem() { throw new Error('storage blocked'); },
  };
  const state = { current: { user: 'u1', workspace: 'wA' } };
  const tasks = [
    { id: 't1', title: 'Zeta', status: 'active' },
    { id: 't2', title: 'Alpha', status: 'active' },
    { id: 't3', title: 'Beta', status: 'complete' },
  ];
  const { sync, calls } = workspaceHarness(blockedStorage, state, tasks);
  const flush = () => new Promise(resolve => setImmediate(resolve));

  sync(makeElement('main'), '/tasks');
  await flush();
  state.current = { user: 'u1', workspace: 'wB' };
  const main = makeElement('main');
  sync(main, '/tasks');
  await flush();
  assert.deepEqual(calls, ['/workspaces/wA/tasks', '/workspaces/wB/tasks']);

  const view = main.children[0];
  const find = label => descendants(view).find(node => node.textContent === label);
  const cards = () => descendants(view.results).filter(node => node.className === 'on-task-card')
    .map(card => card.children[0].textContent);

  find('Board').click();
  assert.deepEqual(cards(), ['Zeta', 'Alpha', 'Beta']);

  const sort = descendants(view).find(node => node['aria-label'] === 'Sort');
  sort.value = 'title';
  sort.onchange();
  assert.deepEqual(cards(), ['Alpha', 'Zeta', 'Beta']);

  const status = descendants(view).find(node => node['aria-label'] === 'Status');
  status.value = 'complete';
  status.onchange();
  assert.deepEqual(cards(), ['Beta']);
});

test('an empty workspace shows a single message in both List and Board', async () => {
  const view = await renderTasks([]);
  const messages = () => view.results.children.map(node => node.textContent);
  assert.deepEqual(messages(), ['No tasks in this workspace yet.']);
  descendants(view).find(node => node.textContent === 'Board').click();
  assert.deepEqual(messages(), ['No tasks in this workspace yet.']);
});

test('Board groups unknown phases in Other and keeps the original task links', async () => {
  const tasks = [
    { id: 'a', title: 'Draft', status: 'active' },
    { id: 'b/2', title: 'Check notes', status: 'waiting' },
    { id: 'c', title: 'Follow up', status: 'paused' },
  ];
  const view = await renderTasks(tasks);
  const links = node => descendants(node).filter(child => child.tag === 'a').map(link => link.href);
  const expected = ['/tasks?id=a', '/tasks?id=b%2F2', '/tasks?id=c'];
  assert.deepEqual(links(view.results), expected);

  descendants(view).find(node => node.textContent === 'Board').click();
  const lanes = () => descendants(view.results).filter(node => node.className === 'on-task-lane');
  const populated = () => lanes().filter(lane => links(lane).length)
    .map(lane => [lane.children[0].textContent, links(lane)]);
  const allStatuses = [
    ['Active · 1', ['/tasks?id=a']],
    ['Other · 2', ['/tasks?id=b%2F2', '/tasks?id=c']],
  ];
  assert.deepEqual(populated(), allStatuses);

  const status = descendants(view).find(node => node['aria-label'] === 'Status');
  status.value = 'active';
  status.onchange();
  assert.deepEqual(lanes().map(lane => lane.children[0].textContent), ['Active · 1']);
  assert.deepEqual(links(view.results), ['/tasks?id=a']);

  status.value = '';
  status.onchange();
  assert.deepEqual(populated(), allStatuses);
  descendants(view).find(node => node.textContent === 'List').click();
  assert.deepEqual(links(view.results), expected);
  assert.deepEqual(tasks.map(task => task.status), ['active', 'waiting', 'paused']);
});
