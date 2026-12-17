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
    setAttribute() {},
    addEventListener() {},
    querySelector() {
      element.results ??= makeElement('div');
      return element.results;
    },
    querySelectorAll() { return []; },
  };
  return element;
}

async function dueDateLabels(dueDates) {
  const tasks = dueDates.map((due_date, index) => ({
    id: 't' + index,
    title: 'Task ' + index,
    owner_name: 'Owner',
    status: 'active',
    due_date,
  }));
  const sync = nativeTasks({
    doc: {},
    element: makeElement,
    button: (label) => makeElement('button', '', label),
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
  const view = main.children[0];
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
