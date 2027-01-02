'use strict';

const byId = id => document.getElementById(id);
const invoke = (command, args) => window.__TAURI_INTERNALS__.invoke(command, args);
const request = payload => invoke('spark_request', { request: payload });
const layout = byId('layout');
const list = byId('task-list');
const detail = byId('detail');
const createSection = byId('create');
const createForm = byId('create-form');
const dialog = byId('task-dialog');
const editedGoal = byId('edited-goal');
const newTask = byId('new-task');
const retryRefresh = byId('retry-refresh');
const timestamp = new Intl.DateTimeFormat(undefined, { dateStyle: 'medium', timeStyle: 'medium' });
const authError = 'Return to the signed-in Omnix workspace and reopen Spark.';
const labels = {
  queued: 'Queued', running: 'Checking sources', scheduled: 'Scheduled', paused: 'Paused',
  completed: 'Completed', failed: 'Failed', cancelled: 'Cancelled', expired: 'Expired',
  baseline: 'Baseline saved', changed: 'Changed', unchanged: 'Unchanged',
};
const terminal = new Set(['completed', 'failed', 'cancelled', 'expired']);
const pending = {
  create: 'Creating task…', edit_goal: 'Saving goal…', run_now: 'Queuing a check…',
  pause: 'Pausing task…', resume: 'Resuming task…', cancel: 'Cancelling task…', delete: 'Deleting task…',
};
const success = {
  create: 'Task created.', edit_goal: 'Task goal saved.', run_now: 'Check queued.',
  pause: 'Task paused.', resume: 'Task resumed.', cancel: 'Task cancelled. Saved results are available.',
  delete: 'Task and saved results deleted.',
};

let tasks = [];
let selected = '';
let creating = false;
let listCursor = '';
let loading = false;
let saving = false;
let locked = false;
let schedulerBlocked = false;
let statusRefresh;
let sequence = 0;
let createId;
let detailKey = '';
let listKey = '';
let confirmation;

function element(tag, text, className) {
  const node = document.createElement(tag);
  if (text !== undefined) node.textContent = text;
  if (className) node.className = className;
  return node;
}

function button(text, action, className) {
  const node = element('button', text, className);
  node.type = 'button';
  node.addEventListener('click', action);
  return node;
}

const now = () => Date.now() / 1000;
const date = time => timestamp.format(time * 1000);
const cadence = task => task.quick ? 'Quick test' : task.daily ? 'Daily' : 'On request';
const currentTask = () => tasks.find(task => task.id === selected);
const errorText = (error, fallback) => typeof error === 'string' && error.trim() ? error : fallback;

function announce(message) {
  const region = byId('announcement');
  if (region.textContent !== message) region.textContent = message;
}

function feedback(id, message, error = false) {
  const node = byId(id);
  node.textContent = message;
  node.toggleAttribute('data-error', error);
  if (id === 'feedback') {
    node.hidden = !message;
    if (message) announce(message);
  }
}

function syncFeedback(message, { error = false, retry = false } = {}) {
  const banner = byId('sync-feedback');
  const focused = banner.contains(document.activeElement);
  const changed = byId('sync-message').textContent !== message;
  byId('sync-message').textContent = message;
  banner.toggleAttribute('data-error', error);
  banner.hidden = !message;
  retryRefresh.hidden = !retry;
  if (message && changed) announce(message);
  if (focused && !retry && !layout.hidden) focusTasks();
}

function updateSchedulerWarning(blocked) {
  schedulerBlocked = blocked;
  const warning = byId('scheduler-warning');
  const message = blocked && !locked ? 'Spark couldn’t save progress. Checks are blocked.' : '';
  if (warning.textContent !== message) warning.textContent = message;
}

function lockPanel() {
  sequence += 1;
  updateSchedulerWarning(false);
  if (locked) return;
  const moveFocus = layout.contains(document.activeElement) || dialog.open || document.activeElement === retryRefresh;
  locked = true;
  layout.hidden = true;
  byId('skip-to-content').hidden = true;
  if (dialog.open) dialog.close();
  createForm.reset();
  syncDuration();
  editedGoal.value = '';
  tasks = [];
  selected = listCursor = '';
  creating = false;
  createId = undefined;
  listKey = detailKey = '';
  list.replaceChildren();
  detail.replaceChildren();
  feedback('feedback', '');
  feedback('dialog-feedback', '');
  syncFeedback(authError, { error: true });
  if (moveFocus) byId('sync-message').focus();
}

function uuid() {
  const bytes = crypto.getRandomValues(new Uint8Array(16));
  bytes[6] = (bytes[6] & 15) | 64;
  bytes[8] = (bytes[8] & 63) | 128;
  const hex = Array.from(bytes, byte => byte.toString(16).padStart(2, '0')).join('');
  return hex.replace(/^(........)(....)(....)(....)/, '$1-$2-$3-$4-');
}

function focusContent() {
  (detail.hidden ? byId('create-heading') : byId('detail-heading'))?.focus();
}

const taskButtons = () => [...list.querySelectorAll('.task-row')];

function focusTasks() {
  const row = taskButtons().find(item => item.dataset.key === selected);
  (row || newTask).focus();
}

function setListCursor(id) {
  listCursor = id;
  for (const row of taskButtons()) row.tabIndex = row.dataset.key === id ? 0 : -1;
}

function showNew() {
  selected = '';
  creating = true;
  feedback('feedback', '');
  render();
  byId('goal').focus();
}

function showTask(id) {
  selected = listCursor = id;
  creating = false;
  feedback('feedback', '');
  render();
  focusContent();
}

function renderList() {
  const key = JSON.stringify([selected, tasks.map(task => [task.id, task.goal, task.status, cadence(task)])]);
  if (key === listKey) return;
  listKey = key;
  const active = document.activeElement;
  const focused = list.contains(active) ? active.dataset.key : '';
  if (!tasks.some(task => task.id === listCursor)) listCursor = selected || tasks[0]?.id || '';
  const rows = tasks.map(task => {
    const item = element('li');
    const row = button('', () => showTask(task.id), 'task-row');
    row.dataset.key = task.id;
    row.tabIndex = task.id === listCursor ? 0 : -1;
    if (task.id === selected) row.setAttribute('aria-current', 'true');
    row.append(element('strong', task.goal), element('span', labels[task.status] + ' · ' + cadence(task), 'task-meta'));
    item.append(row);
    return item;
  });
  list.replaceChildren(...(rows.length ? rows : [element('li', 'No tasks yet', 'muted')]));
  if (focused) {
    const previous = taskButtons().find(row => row.dataset.key === focused);
    if (previous) previous.focus({ preventScroll: true });
    else focusTasks();
  }
}

function focusDetail(key, preventScroll = false) {
  if (detail.hidden) {
    focusContent();
    return;
  }
  const replacement = { pause: 'resume', resume: 'pause', retry: 'pause', run_now: 'pause' };
  const targets = [...detail.querySelectorAll('[data-key]')];
  const target = targets.find(node => node.dataset.key === key)
    || targets.find(node => node.dataset.key === replacement[key])
    || byId('detail-heading');
  const disclosure = target.closest('details:not([open])');
  (disclosure?.querySelector('summary') || target).focus({ preventScroll });
}

function render() {
  layout.hidden = false;
  byId('skip-to-content').hidden = false;
  renderList();
  const task = currentTask();
  createSection.hidden = !!task;
  detail.hidden = !task;
  const time = now();
  const key = task ? JSON.stringify([task.id, task.version, time >= task.expires_at, taskNote(task, time)]) : '';
  if (key === detailKey) return;

  const sameTask = task && detail.dataset.task === task.id;
  const openRuns = new Set(sameTask ? [...detail.querySelectorAll('details[open]')].map(node => node.dataset.run) : []);
  const active = document.activeElement;
  const focused = sameTask && detail.contains(active) ? active.dataset.key : '';
  detailKey = key;
  detail.replaceChildren();
  detail.dataset.task = task?.id || '';
  if (!task) return;
  renderTask(task, openRuns, time);
  markBusy();
  if (focused) focusDetail(focused, true);
}

function taskNote(task, time) {
  if (task.quick && task.status === 'scheduled') {
    return 'Baseline saved. Spark will check once more, then stop. Run now brings the second check forward.';
  }
  if (task.status === 'completed' && task.quick && task.runs.length === 2) {
    return 'Quick test complete. No more checks are scheduled.';
  }
  if (task.status === 'queued') {
    const retries = task.runs.at(-1)?.steps.filter(step => !step.outcome && step.attempts && step.due_at > time) || [];
    if (retries.length) return 'A source check is waiting to retry. Next retry ' + date(Math.min(...retries.map(step => step.due_at))) + '.';
    return 'Waiting for Spark to check the remaining sources.';
  }
  if (task.status === 'paused') return 'Checks are paused. Resume to continue with your saved results.';
  if (task.status === 'cancelled') return 'Future checks have stopped. You can still review saved results.';
  if (task.status === 'failed') return time < task.expires_at
    ? 'Review the source errors below. Retry task starts a new run.'
    : 'Review the source errors below. This task has reached its expiry.';
  if (task.status === 'expired') return 'This task reached its expiry. Saved results are available below.';
  return '';
}

function renderTask(task, openRuns, time) {
  const header = element('div', undefined, 'detail-head');
  const title = element('h2', task.goal);
  title.id = 'detail-heading';
  title.dataset.key = 'heading';
  title.tabIndex = -1;
  const status = element('strong', labels[task.status], 'task-status');
  status.dataset.status = task.status;
  const timing = task.status === 'scheduled' ? 'Next check ' + date(task.due_at) : cadence(task);
  const meta = element('div', undefined, 'task-meta');
  meta.append(status, element('span', timing), element('span', 'Expires ' + date(task.expires_at)));
  const controls = element('div', undefined, 'actions');
  const available = task.expires_at > time;
  const action = (key, text, confirm = false, focusKey = key) => {
    const node = button(text, () => {
      if (saving) return;
      if (confirm) confirmTask(task, key);
      else changeTask(task, key);
    });
    node.dataset.key = focusKey;
    node.dataset.mutation = '';
    controls.append(node);
  };
  if (available && ['completed', 'scheduled'].includes(task.status)) action('run_now', 'Run now');
  if (available && task.status === 'failed') action('run_now', 'Retry task', false, 'retry');
  if (available && ['queued', 'running', 'scheduled'].includes(task.status)) action('pause', 'Pause');
  if (available && task.status === 'paused') action('resume', 'Resume');
  action('edit_goal', 'Edit goal', true);
  if (terminal.has(task.status)) action('delete', 'Delete task', true);
  else action('cancel', 'Cancel task', true);
  header.append(title, meta);
  const note = taskNote(task, time);
  if (note) header.append(element('p', note, 'task-note'));
  header.append(controls);
  detail.append(header);

  const history = element('section', undefined, 'detail-section');
  const latest = task.runs.at(-1);
  history.append(element('h3', 'Latest run'));
  if (latest) {
    history.append(renderRun(task, latest, time));
    if (task.runs.length > 1) history.append(element('h3', 'Check history', 'history-heading'));
    for (const run of task.runs.slice(0, -1).reverse()) {
      const disclosure = element('details');
      disclosure.dataset.run = run.id;
      disclosure.open = openRuns.has(run.id);
      const summary = element('summary', date(run.started_at) + ' · ' + runSummary(run));
      summary.dataset.key = 'run:' + run.id;
      disclosure.append(summary, renderRun(task, run, time, false));
      history.append(disclosure);
    }
  }
  detail.append(history);

  const activity = element('details', undefined, 'detail-section');
  activity.dataset.run = 'activity';
  activity.open = openRuns.has('activity');
  const log = element('ol', undefined, 'activity');
  for (const event of [...task.activity].reverse()) {
    const row = element('li');
    const time = element('time', date(event.at), 'muted');
    time.dateTime = new Date(event.at * 1000).toISOString();
    row.append(time, element('span', event.message), element('small', event.actor === 'user' ? 'You' : 'Spark', 'muted'));
    log.append(row);
  }
  const activityTitle = element('summary', 'Activity log');
  activityTitle.dataset.key = 'activity';
  activity.append(activityTitle, log);
  detail.append(activity);
}

function runSummary(run) {
  const summary = [labels[run.status]];
  for (const status of ['changed', 'unchanged', 'baseline', 'failed']) {
    const count = run.steps.filter(step => step.outcome?.status === status).length;
    if (count) summary.push(count + ' ' + (status === 'baseline' ? (count === 1 ? 'baseline' : 'baselines') : status));
  }
  return summary.join(' · ');
}

function formatBytes(bytes) {
  return bytes.toLocaleString() + (bytes === 1 ? ' byte' : ' bytes');
}

function evidenceText(task, run, index, outcome) {
  if (outcome.error) return outcome.error;
  const size = formatBytes(outcome.bytes);
  if (outcome.status !== 'changed') return date(outcome.at) + ' · ' + size;
  // Failed reads never replace the saved digest. Compare with the last success.
  for (let i = task.runs.indexOf(run) - 1; i >= 0; i--) {
    const previous = task.runs[i].steps[index].outcome;
    if (previous?.bytes == null) continue;
    const delta = outcome.bytes - previous.bytes;
    const difference = delta === 0 ? 'same size, different content'
      : (delta > 0 ? '+' : '−') + formatBytes(Math.abs(delta));
    return date(outcome.at) + ' · ' + size + ' · ' + difference + ' since ' + date(previous.at);
  }
  return date(outcome.at) + ' · ' + size;
}

function renderRun(task, run, time, showHeading = true) {
  const block = element('div');
  if (showHeading) block.append(element('p', date(run.started_at) + ' · ' + runSummary(run), 'muted'));
  const evidence = element('ul', undefined, 'evidence');
  task.sources.forEach((source, index) => {
    const step = run.steps[index];
    const row = element('li');
    const cite = button('', async () => {
      try {
        await invoke('spark_open_source', { id: task.id, index });
      } catch (error) {
        if (error === authError) lockPanel();
        else feedback('feedback', errorText(error, 'Spark could not open this source.'), true);
      }
    }, 'source-link');
    cite.append(element('span', source.url));
    cite.title = source.url;
    cite.dataset.key = 'source:' + run.id + ':' + index;
    const outcome = step.outcome;
    let label = 'Pending';
    if (outcome) label = labels[outcome.status];
    else if (['paused', 'cancelled', 'expired'].includes(run.status)) label = labels[run.status];
    else if (run.status === 'running' && step.lease_until > time) label = 'Checking';
    else if (step.attempts && step.due_at > time) label = 'Retry scheduled';
    else if (step.attempts) label = 'Waiting for another check';

    const result = element('span', label, 'result');
    if (outcome) result.dataset.status = outcome.status;
    row.append(cite, result);
    if (outcome) {
      row.append(element('small', evidenceText(task, run, index, outcome), 'muted'));
    } else if (label === 'Retry scheduled') {
      row.append(element('small', 'Next attempt ' + date(step.due_at), 'muted'));
    }
    evidence.append(row);
  });
  block.append(evidence);
  return block;
}

function accept(next) {
  tasks = next;
  if (!creating && !currentTask()) selected = tasks[0]?.id || '';
}

function refreshSchedulerStatus(serial) {
  statusRefresh ??= Promise.resolve()
    .then(() => invoke('spark_status'))
    .then(status => {
      if (serial === sequence && typeof status?.scheduler_storage_blocked === 'boolean') {
        updateSchedulerWarning(status.scheduler_storage_blocked);
      }
    })
    .catch(error => {
      if (error === authError) lockPanel();
    })
    .finally(() => { statusRefresh = undefined; });
  return statusRefresh;
}

async function refresh() {
  if (loading || saving) return;
  loading = true;
  retryRefresh.setAttribute('aria-disabled', 'true');
  const serial = sequence;
  const schedulerStatus = refreshSchedulerStatus(serial);
  try {
    const next = await request({ kind: 'list' });
    if (locked) await schedulerStatus;
    if (serial !== sequence) return;
    const previous = currentTask();
    const opening = layout.hidden;
    const recovering = locked || !retryRefresh.hidden;
    locked = false;
    updateSchedulerWarning(schedulerBlocked);
    accept(next);
    render();
    syncFeedback('');
    const task = currentTask();
    if (recovering) announce('Task list refreshed.');
    else if (opening) announce(tasks.length ? 'Spark tasks loaded.' : 'Spark is ready. No tasks yet.');
    else if (!dialog.open && previous && task?.id === previous.id &&
      (task.status !== previous.status || taskNote(task, now()) !== taskNote(previous, now()))) {
      if (!byId('feedback').hasAttribute('data-error')) feedback('feedback', '');
      announce(labels[task.status] + '. ' + taskNote(task, now()));
    }
  } catch (error) {
    if (error === authError) {
      lockPanel();
      return;
    }
    if (serial !== sequence) return;
    const intro = layout.hidden ? 'Spark could not load tasks.' : 'Spark could not refresh tasks. Showing the last available view.';
    syncFeedback(intro + ' ' + errorText(error, 'Try refreshing again.'), { error: true, retry: true });
  } finally {
    loading = false;
    retryRefresh.removeAttribute('aria-disabled');
  }
}

function markBusy() {
  for (const control of [createForm.querySelector('[type="submit"]'), ...detail.querySelectorAll('[data-mutation]'),
    byId('dialog-submit'), byId('dialog-back')]) {
    if (saving) control.setAttribute('aria-disabled', 'true');
    else control.removeAttribute('aria-disabled');
  }
  editedGoal.readOnly = saving;
  byId('use-example').disabled = saving || !!byId('goal').value || !!byId('sources').value;
}

async function mutate(payload, { onSaved, inDialog = false } = {}) {
  if (saving || locked) return;
  saving = true;
  sequence += 1;
  const command = payload.action || payload.kind;
  const region = inDialog ? 'dialog-feedback' : 'feedback';
  feedback(region, pending[command]);
  markBusy();
  let failed = false;
  try {
    const next = await request(payload);
    if (locked) return;
    accept(next);
    onSaved?.();
    render();
    syncFeedback('');
    if (inDialog) {
      feedback('dialog-feedback', '');
      dialog.close();
    }
    feedback('feedback', success[command]);
  } catch (error) {
    if (error === authError) lockPanel();
    else {
      feedback(region, errorText(error, 'Spark could not complete the request.'), true);
      failed = true;
    }
  } finally {
    saving = false;
    markBusy();
    if (failed) refresh();
  }
}

function changeTask(task, action) {
  mutate({ kind: 'change', id: task.id, version: task.version, action });
}

function confirmTask(task, action) {
  if (confirmation) return;
  const edit = action === 'edit_goal';
  const remove = action === 'delete';
  byId('dialog-title').textContent = edit ? 'Edit task goal' : remove ? 'Delete task?' : 'Cancel task?';
  const description = byId('dialog-description');
  description.hidden = edit;
  description.textContent = remove ? 'Delete this task and its saved results from this device.' : 'Stop future checks for this task. You can still review saved results.';
  if (edit) dialog.removeAttribute('aria-describedby');
  else dialog.setAttribute('aria-describedby', 'dialog-description');
  editedGoal.hidden = byId('edit-label').hidden = !edit;
  editedGoal.required = edit;
  editedGoal.value = edit ? task.goal : '';
  const submit = byId('dialog-submit');
  submit.textContent = edit ? 'Save goal' : remove ? 'Delete task' : 'Cancel task';
  submit.className = edit ? 'primary' : 'danger';
  feedback('dialog-feedback', '');
  confirmation = { id: task.id, action, goal: task.goal };
  dialog.showModal();
  (edit ? editedGoal : byId('dialog-back')).focus();
}

byId('dialog-back').addEventListener('click', () => { if (!saving) dialog.close(); });
dialog.addEventListener('cancel', event => { if (saving) event.preventDefault(); });
dialog.addEventListener('close', () => {
  const closed = confirmation;
  confirmation = undefined;
  editedGoal.value = '';
  if (!closed || locked) return;
  if (closed.id === selected) focusDetail(closed.action);
  else if (selected) focusContent();
  else newTask.focus();
});

byId('dialog-form').addEventListener('submit', event => {
  event.preventDefault();
  if (!confirmation || saving) return;
  const { id, action, goal } = confirmation;
  const index = tasks.findIndex(task => task.id === id);
  const task = tasks[index];
  if (!task || (action === 'delete' && !terminal.has(task.status)) || (action === 'cancel' && terminal.has(task.status))) {
    feedback('dialog-feedback', 'This action is no longer available. Close this dialog to review the task list.', true);
    return;
  }
  if (action === 'edit_goal' && task.goal !== goal) {
    confirmation.goal = task.goal;
    feedback('dialog-feedback', 'The saved goal changed to “' + task.goal + '”. Review your draft, then choose Save goal again to apply it.', true);
    return;
  }

  const payload = action === 'edit_goal'
    ? { kind: 'edit_goal', id, version: task.version, goal: editedGoal.value }
    : { kind: 'change', id, version: task.version, action };
  mutate(payload, {
    inDialog: true,
    onSaved: () => {
      if (action === 'delete') {
        selected = tasks[index]?.id || tasks.at(-1)?.id || '';
        creating = !selected;
      }
    },
  });
});

list.addEventListener('focusin', event => {
  if (event.target.matches('.task-row')) setListCursor(event.target.dataset.key);
});
list.addEventListener('keydown', event => {
  if (!event.target.matches('.task-row') || !['ArrowUp', 'ArrowDown', 'Home', 'End'].includes(event.key)) return;
  event.preventDefault();
  const rows = taskButtons();
  const index = rows.indexOf(event.target);
  const next = {
    ArrowUp: Math.max(0, index - 1), ArrowDown: Math.min(rows.length - 1, index + 1),
    Home: 0, End: rows.length - 1,
  }[event.key];
  rows[next]?.focus();
});

newTask.addEventListener('click', showNew);
byId('back-to-tasks').addEventListener('click', focusTasks);
byId('skip-to-content').addEventListener('click', event => {
  event.preventDefault();
  focusContent();
});
retryRefresh.addEventListener('click', async () => {
  if (loading || saving) return;
  retryRefresh.textContent = 'Refreshing…';
  announce('Refreshing Spark tasks…');
  await refresh();
  retryRefresh.textContent = 'Retry refresh';
});

function sourceUrls(text) {
  return text.split(/\r?\n/).map(line => line.trim()).filter(Boolean);
}

function syncSourceCount() {
  const output = byId('source-count');
  const count = sourceUrls(byId('sources').value).length;
  const message = count + ' of 5' + (count > 5 ? ' (over limit)' : '');
  if (output.value !== message) output.value = message;
}

function syncDuration() {
  const duration = byId('duration');
  const mode = byId('schedule').value;
  const daily = mode === 'daily';
  byId('schedule-help').textContent = mode === 'quick'
    ? 'Check now, then check once more 30 seconds after a successful first run. Keep Omnix open.'
    : daily ? 'Check now and every 24 hours until expiry. A failed run waits for your review.'
      : 'Check now. Use Run now to compare again before expiry.';
  duration.options[0].disabled = daily;
  if (daily && duration.value === '1') duration.value = '7';
}

byId('use-example').addEventListener('click', () => {
  byId('goal').value = 'Check the example page twice';
  byId('sources').value = 'https://example.org/';
  byId('schedule').value = 'quick';
  byId('duration').value = '1';
  createForm.dispatchEvent(new Event('input'));
  syncDuration();
  byId('goal').focus();
});

syncDuration();
syncSourceCount();
byId('schedule').addEventListener('change', syncDuration);
createForm.addEventListener('input', () => {
  syncSourceCount();
  creating = true;
  createId = undefined;
  markBusy();
});
createForm.addEventListener('submit', event => {
  event.preventDefault();
  if (saving) return;
  const data = new FormData(createForm);
  createId ??= uuid();
  const id = createId;
  creating = true;
  mutate({
    kind: 'create', id, goal: data.get('goal'), urls: sourceUrls(data.get('sources')),
    daily: data.get('schedule') === 'daily', quick: data.get('schedule') === 'quick', days: Number(data.get('duration')),
  }, {
    onSaved: () => {
      if (createId !== id) return;
      createId = undefined;
      createForm.reset();
      syncDuration();
      if (creating) {
        const moveFocus = createSection.contains(document.activeElement);
        creating = false;
        selected = listCursor = id;
        if (moveFocus) queueMicrotask(focusContent);
      }
    },
  });
});

syncFeedback('Loading Spark tasks…');
refresh();
window.setInterval(refresh, 2000);
window.addEventListener('focus', refresh);
