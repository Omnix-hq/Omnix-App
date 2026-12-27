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
    link: (label) => makeElement('a', '', label),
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

test('an empty workspace shows a single message in both List and Board', async () => {
  const view = await renderTasks([]);
  const messages = () => view.results.children.map(node => node.textContent);
  assert.deepEqual(messages(), ['No tasks in this workspace yet.']);
  descendants(view).find(node => node.textContent === 'Board').click();
  assert.deepEqual(messages(), ['No tasks in this workspace yet.']);
});
