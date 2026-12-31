import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import vm from 'node:vm';

const source = readFileSync(new URL('../src-tauri/src/desktop_data.js', import.meta.url), 'utf8');
const desktopData = vm.runInNewContext(source + '\ndesktopData');
const data = desktopData({}, { date: value => value ?? '' });

const state = sort => ({ sort, tab: 'All tasks', workspace: { name: 'Engineering' } });
const task = (id, title, updated_at) => ({ id, title, status: 'planned', updated_at, created_at: updated_at });
const ids = result => result.rows.map(row => row.item.id);

test('Name A–Z keeps tied records in a stable order when the input is reversed', () => {
  const items = [task('3', 'Alpha', '2026-12-01'), task('1', 'Alpha', '2026-12-01'), task('2', 'Alpha', '2026-12-01')];
  assert.deepEqual(ids(data.records('/tasks', items, state('Name A–Z'))), ['1', '2', '3']);
  assert.deepEqual(ids(data.records('/tasks', [...items].reverse(), state('Name A–Z'))), ['1', '2', '3']);
});

test('Status breaks ties by name, then by id, regardless of input order', () => {
  const items = [task('2', 'Beta', '2026-12-01'), task('1', 'Alpha', '2026-12-01'), task('3', 'Alpha', '2026-12-01')];
  assert.deepEqual(ids(data.records('/tasks', items, state('Status'))), ['1', '3', '2']);
  assert.deepEqual(ids(data.records('/tasks', [...items].reverse(), state('Status'))), ['1', '3', '2']);
});

test('Newest first breaks timestamp ties by name, then by id, regardless of input order', () => {
  const items = [task('2', 'Beta', '2026-12-01'), task('3', 'Alpha', '2026-12-01'), task('1', 'Alpha', '2026-12-01')];
  assert.deepEqual(ids(data.records('/tasks', items, state('Newest first'))), ['1', '3', '2']);
  assert.deepEqual(ids(data.records('/tasks', [...items].reverse(), state('Newest first'))), ['1', '3', '2']);
});

test('desktop GitHub searches the full section before paging or sorting', () => {
  const github = { repository_full_name: 'studio/demo' };
  const issues = Array.from({ length: 25 }, (_, i) => ({
    issue_number: i + 1, title: 'Report ' + (i + 1), state: i === 24 ? 'closed' : 'open', author_login: i === 24 ? 'Pat' : 'Sam',
  }));
  const records = [...issues, { number: 26, title: 'Release', state: 'draft' }];
  const model = extra => data.records('/github', records, { tab: 'Issues', github, ...extra });
  assert.equal(model().rows.length, 20);
  assert.equal(model({githubPage: 2}).rows.length, 5);
  assert.equal(model({githubQuery: '#25'}).rows[0].item.issue_number, 25);
  assert.equal(model({githubQuery: '@pAT'}).total, 1);
  assert.equal(model({filter: 'Closed', githubPage: 2}).page, 1);
  assert.equal(model({tab: 'Pull requests', filter: 'Draft'}).total, 1);
  assert.equal(model({phone: true}).rows.length, 25);
});

test('unnamed team members get distinct labels numbered within each list', () => {
  const teamState = { tab: 'Members', workspace: { name: 'Engineering' } };
  const items = [
    { id: 'a', role: 'editor' },
    { id: 'b', role: 'editor' },
    { id: 'c', role: 'viewer', full_name: 'Ada Lovelace' },
  ];
  const titles = () => data.records('/team', items, teamState).rows.map(row => row.title);
  assert.deepEqual(titles(), ['Workspace member 1, Editor', 'Workspace member 2, Editor', 'Ada Lovelace']);
  // A second rendering of the same list starts its own numbering.
  assert.deepEqual(titles(), ['Workspace member 1, Editor', 'Workspace member 2, Editor', 'Ada Lovelace']);
});

test('unnamed member numbering restarts at 1 for a different workspace with its own members', () => {
  const engineering = [
    { id: 'eng-uuid-1', role: 'editor' },
    { id: 'eng-uuid-2', role: 'editor' },
  ];
  const design = [
    { id: 'design-uuid-1', role: 'admin' },
    { id: 'design-uuid-2', role: 'admin' },
  ];
  const titles = (workspace, items) => data.records('/team', items, { tab: 'Members', workspace: { name: workspace } }).rows.map(row => row.title);
  assert.deepEqual(titles('Engineering', engineering), ['Workspace member 1, Editor', 'Workspace member 2, Editor']);
  assert.deepEqual(titles('Design', design), ['Workspace member 1, Admin', 'Workspace member 2, Admin']);
  // Labels show the role only, never the member ID.
  for (const title of [...titles('Engineering', engineering), ...titles('Design', design)]) {
    assert.doesNotMatch(title, /uuid/);
  }
});

test('team labels keep name, email and handle precedence and unnamed invitations unchanged', () => {
  const teamState = { tab: 'Members', workspace: { name: 'Engineering' } };
  const items = [
    { id: 'p', role: 'editor', full_name: 'Grace Hopper', email: 'grace@example.com', handle: 'grace' },
    { id: 'q', role: 'editor', email: 'linus@example.com', handle: 'linus' },
    { id: 'r', role: 'viewer', handle: 'ken' },
    { id: 't', role: 'viewer' },
  ];
  const rows = data.records('/team', items, teamState).rows.map(row => row.title);
  assert.deepEqual(rows, ['Grace Hopper', 'linus@example.com', 'ken', 'Workspace member 1, Viewer']);
  // An unnamed invitation keeps the plain label and is not numbered.
  const invitations = [{ id: 's', role: 'editor', status: 'pending' }];
  const invited = data.records('/team', invitations, { tab: 'Invitations', workspace: { name: 'Engineering' } }).rows.map(row => row.title);
  assert.deepEqual(invited, ['Workspace member']);
});
