function desktopViews(icons) {
  const escape = value => String(value ?? '').replace(/[&<>"']/g, char => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' })[char]);
  const icon = name => icons[name] || '';
  function button(label, action, graphic = '', style = '', iconOnly = false, extra = '') {
    return `<button type="button" data-action="${escape(action)}" class="${style}${iconOnly ? ' icon' : ''}"${iconOnly ? ` aria-label="${escape(label)}" title="${escape(label)}"` : ''} ${extra}>${icon(graphic)}${iconOnly ? '' : escape(label)}</button>`;
  }
  const go = (label, route, graphic, style, iconOnly, extra) => button(label, 'nav:' + route, graphic, style, iconOnly, extra);
  const tools = (...controls) => `<div class="tools">${controls.join('')}</div>`;
  const mark = '<span class="mark" aria-hidden="true"></span>';
  const initials = name => (name || 'Omnix').trim().split(/\s+/).slice(0, 2).map(word => word[0]).join('').toUpperCase();
  const avatar = name => `<span class="avatar" aria-hidden="true">${escape(initials(name))}</span>`;
  const heading = (title, description = '', action = '') => `<div class="heading"><div><h1>${escape(title)}</h1>${description ? `<p>${escape(description)}</p>` : ''}</div>${action}</div>`;
  const statusStyle = { Approved: 'ok', Done: 'ok', Indexed: 'ok', Connected: 'ok', Active: 'ok', 'On track': 'ok', Proposed: 'warn', Blocked: 'warn', Invited: 'warn', 'At risk': 'warn', 'Index failed': 'error', 'In progress': 'info', Syncing: 'info' };
  const badge = text => `<span class="badge ${statusStyle[text] || ''}">${escape(text)}</span>`;
  const state = (symbol, title, text, action = '') => `<div class="state">${icon(symbol)}<h2>${escape(title)}</h2><p>${escape(text)}</p>${action}</div>`;
  const notice = (title, text, kind = '') => `<div class="notice ${kind}" role="status"><strong>${escape(title)}</strong>${text ? `<p>${escape(text)}</p>` : ''}</div>`;
  const date = value => value && !Number.isNaN(Date.parse(value)) ? new Intl.DateTimeFormat('en-US', { month: 'short', day: 'numeric' }).format(new Date(value.length === 10 ? value + 'T12:00:00' : value)) : '—';
  const time = value => value && !Number.isNaN(Date.parse(value)) ? new Intl.DateTimeFormat(undefined, { hour: 'numeric', minute: '2-digit' }).format(new Date(value)) : '';
  function safeURL(value) {
    if (typeof value !== 'string' || !value.trim()) return '';
    try {
      const url = new URL(value, location.origin);
      if (url.protocol === 'https:') return url.href;
    } catch { /* Unavailable links stay out of the view. */ }
    return '';
  }

  const profilePhoto = value => /^data:image\/(?:png|jpeg|webp);base64,/.test(value) ? value : safeURL(value);

  const groups = [
    ['', [['Home', '/dashboard', 'House'], ['New chat', '/chat', 'SquarePen'], ['Search', '/search', 'Search'], ['Inbox', '/notifications', 'Inbox']]],
    ['Workspace', [['Discussions', '/conversations', 'MessagesSquare'], ['Decisions', '/decisions', 'BookOpen'], ['Tasks', '/tasks', 'ListTodo'], ['Initiatives', '/initiatives', 'Flag']]],
    ['Resources', [['Sources', '/sources', 'FolderOpen'], ['Integrations', '/integrations', 'Plug'], ['Team', '/team', 'Users'], ['Analytics', '/analytics', 'ChartNoAxesColumn']]],
  ];
  const labels = Object.fromEntries(groups.flatMap(([, items]) => items.map(([label, path]) => [path, label])));
  Object.assign(labels, { '/history': 'Conversations', '/workspace': 'Workspaces', '/settings': 'Settings', '/github': 'GitHub issues' });

  function shell(view, body) {
    const { path, workspace, profile, recents, unread, collapsed } = view;
    const name = profile?.display_name || profile?.username || 'Settings';
    const nav = [...groups, ['Recent chats', recents.map(chat => [chat.title || 'Untitled conversation', '/chat?conversation=' + encodeURIComponent(chat.id), 'History'])]];
    const rail = nav.filter(([, items]) => items.length).map(([label, items]) => `<nav class="nav${label === 'Recent chats' ? ' recent' : ''}" aria-label="${label || 'Main navigation'}">${label ? `<h3>${label}</h3>` : ''}${items.map(([title, route, symbol]) => {
      const active = route.includes('?') ? !view.thread && route === view.route : route === path;
      const copy = title === 'Inbox' && unread ? `${title} · ${unread}` : title;
      return `<button type="button" class="plain" data-action="nav:${escape(route)}" aria-label="${escape(title)}" title="${escape(title)}" ${active ? 'aria-current="page"' : ''}>${icon(symbol)}<span>${escape(copy)}</span></button>`;
    }).join('')}</nav>`).join('');
    const selector = `<button type="button" class="workspaceButton" aria-label="Switch workspace" data-action="switch" aria-haspopup="dialog">${mark}<span class="workspace-copy"><strong>${escape(workspace?.name || 'Choose a workspace')}</strong>${workspace?.organization ? `<small>${escape(workspace.organization)}</small>` : ''}</span>${icon('ChevronsUpDown')}</button>`;
    const photo = profilePhoto(profile?.avatar_url);
    const footer = `<button type="button" class="profile-button plain" aria-label="Settings" data-action="nav:/settings">${photo ? `<img src="${escape(photo)}" alt="" class="avatar">` : avatar(name)}<span class="grow">${escape(name)}</span>${icon('Settings')}</button>`;
    const title = view.thread?.title || labels[path] || 'Home';
    const topbar = path === '/dashboard' ? go('Search', '/search', 'Search') : path === '/chat' && view.thread ? tools(button(view.evidence ? 'Hide sources' : 'Sources', 'evidence', 'PanelRight', '', false, 'data-source-trigger="toolbar"'), button('Conversation options', 'chat-options', 'MoreHorizontal', 'plain', true)) : path === '/chat' ? go('Conversations', '/history', 'History') : path === '/conversations' ? button('New discussion', 'create', 'Plus', 'primary') : view.details ? tools(button('Edit', 'edit', 'SquarePen'), button('Record options', 'record-options', 'MoreHorizontal', 'plain', true)) : '';
    const chrome = `<header class="titlebar" data-tauri-drag-region="deep"><div class="row">${button('Toggle navigation', 'collapse', 'PanelLeft', 'plain', true, `aria-expanded="${!collapsed}" data-tauri-drag-region="false"`)}</div><span>Omnix</span></header>`;
    const update = view.appUpdate ? button('Update', 'app-update', 'Download', 'update-button', collapsed, 'aria-haspopup="dialog"') : '';
    return `<div class="window">${chrome}<div class="shell${collapsed ? ' collapsed' : ''}"><aside class="sidebar">${selector}${rail}${update}${footer}</aside><div class="surface"><div class="crumb"><span class="row">${escape(workspace?.name || 'Omnix')}${icon('ChevronRight')}<strong>${escape(title)}</strong></span>${topbar}</div><div class="viewport">${body}</div></div></div></div>`;
  }

  function row(title, subtitle, graphic, target, extra = '', className = '') {
    return `<button type="button" class="record-row ${className}" data-action="${escape(target)}">${graphic ? `<span class="icon-bubble">${icon(graphic)}</span>` : ''}<span class="grow"><strong>${escape(title)}</strong>${subtitle ? `<small>${escape(subtitle)}</small>` : ''}</span>${extra || icon('ChevronRight')}</button>`;
  }

  function segments(items, active) {
    return `<div class="segments" role="group" aria-label="View">${items.map(title => button(title, 'tab:' + title, '', '', false, `aria-pressed="${title === active}"`)).join('')}</div>`;
  }

  function composer(view, mode = 'new') {
    const title = mode === 'reply' ? `Reply to ${view.channel?.name || 'discussion'}…` : mode === 'follow' ? 'Ask a follow-up…' : `Ask about ${view.workspace?.name || 'your workspace'}…`;
    if (view.phone) {
      const send = view.streaming ? button('Stop', 'stop', 'X', 'primary', true) : `<button type="submit" class="primary icon" aria-label="Send" ${view.draft.trim() && !view.busy ? '' : 'disabled'}>${icon('ArrowUp')}</button>`;
      return `<div class="mobile-composer"><form id="composer"><div class="row"><textarea id="draft" rows="1" aria-label="${escape(title)}" placeholder="${escape(title)}" maxlength="12000">${escape(view.draft)}</textarea>${send}</div>${tools(button('Attach file', 'attach', 'Paperclip', 'plain', true), mode === 'reply' ? '' : button(view.contextLabel || 'Workspace context', 'context', 'Folder', 'plain'), ...view.attachments.map((file, index) => button(file.name, 'detach:' + index, 'X', 'plain')))}<input type="file" id="attach" hidden></form></div>`;
    }
    return `<form class="composer" id="composer"><textarea id="draft" aria-label="${escape(title)}" placeholder="${escape(title)}" maxlength="12000">${escape(view.draft)}</textarea><div class="row spread">${tools(button('Attach file', 'attach', 'Paperclip', 'plain', true), mode === 'reply' ? '' : button(view.contextLabel || 'Workspace context', 'context', 'Folder', 'plain') + button(view.modeLabel || 'Auto', 'model', '', 'plain'), ...view.attachments.map((file, index) => button(file.name, 'detach:' + index, 'X', 'plain')))}${view.streaming ? button('Stop', 'stop', 'X') : `<button type="submit" class="primary" ${view.draft.trim() && !view.busy ? '' : 'disabled'}>${icon('ArrowUp')}Send</button>`}</div><input type="file" id="attach" hidden></form>`;
  }

  const starters = () => tools(button('Summarize release readiness', 'starter'), go('Find a past decision', '/decisions'), go('Review open action items', '/tasks'));
  function home(view) {
    const list = items => `<div class="card record-list">${items.map(item => row(item.title, item.subtitle, item.icon, 'nav:' + item.route)).join('')}</div>`;
    return `<main class="content home">${heading(`${view.workspace.name} workspace`, 'Pick up a conversation, ask a question, or review what needs your attention.')}${composer(view)}${starters()}<div class="two"><section><h2>Continue working</h2>${view.work.length ? list(view.work) : '<p>No recent work yet.</p>'}</section><section><h2>Needs attention</h2>${view.attention.length ? list(view.attention) : '<p>You’re caught up.</p>'}</section></div></main>`;
  }

  function newChat(view) {
    if (view.phone) return `<div class="phone-chat"><main class="content phone-body">${heading('New chat', `Ask a question about ${view.workspace.name} or attach a file.`)}${view.chatError ? notice('Couldn’t complete the response', view.chatError, 'error') + button('Retry', 'chat-retry', 'RefreshCw') : ''}</main>${composer(view)}</div>`;
    return `<main class="content chat-start">${heading('What are you working on?', `Ask a question about ${view.workspace.name} or attach a file to add context.`)}${composer(view)}${starters()}${view.chatError ? notice('Couldn’t complete the response', view.chatError, 'error') : ''}</main>`;
  }

  function textBody(value) {
    return escape(value).replace(/\*\*([^*\n]+)\*\*/g, '<strong>$1</strong>');
  }

  function sourceTrigger(message, source, control) {
    const key = JSON.stringify([message.id || message.created_at, source.id || source.url || source.title, source.label, control]);
    return `data-source-trigger="${escape(key)}"`;
  }

  function answerBody(message, index) {
    const occurrences = new Map();
    return textBody(message.content).replace(/\[([SW]\d{1,4})\]/g, (citation, label) => {
      const position = message.sources?.findIndex(source => source.label === label) ?? -1;
      const fallback = label[0] === 'S' ? Number(label.slice(1)) - 1 : -1;
      const sourceIndex = position >= 0 ? position : fallback;
      const source = message.sources?.[sourceIndex];
      if (!source) return citation;
      const occurrence = (occurrences.get(label) || 0) + 1;
      occurrences.set(label, occurrence);
      const name = `Source ${sourceIndex + 1}${source.title ? ': ' + source.title : ''}`;
      const trigger = sourceTrigger(message, source, `${label}:${occurrence}`);
      return button(String(sourceIndex + 1), `source:${index}:${sourceIndex}`, '', 'selected citation', false,
        `${trigger} aria-label="${escape(name)}"`);
    });
  }

  function thread(view) {
    const sourceItems = view.messages.flatMap((message, index) => (message.sources || []).map((source, position) => ({ source, key: `${index}:${position}` })));
    const messages = view.messages.map((message, index) => message.role === 'user'
      ? `<p class="bubble">${textBody(message.content)}</p>`
      : `<article class="message"><div class="row">${mark}<strong>Omnix</strong><small>${time(message.created_at)}</small></div>${message.content ? `<div class="answer">${answerBody(message, index)}</div>` : ''}${message.sources?.length ? tools(...message.sources.map((source, position) => button(source.title || 'Source ' + (position + 1), `source:${index}:${position}`, 'FileText', '', false, sourceTrigger(message, source, 'list')))) : ''}</article>`).join('');
    const selected = sourceItems.find(item => item.key === view.evidence)?.source || sourceItems.at(-1)?.source;
    const sourceLink = selected && safeURL(selected.url);
    const inspector = view.evidence ? `<aside class="inspector" aria-label="Sources"><div class="row spread"><h2>Sources</h2>${button('Close sources', 'evidence', 'X', 'plain', true)}</div>${segments(['Evidence', 'All sources'], view.sourceTab)}${view.sourceTab === 'Evidence' && selected ? `<div class="card"><h3>${escape(selected.title || 'Source')}</h3><p>${escape(selected.excerpt || selected.snippet || selected.quote || selected.content || '')}</p>${sourceLink ? `<a href="${escape(sourceLink)}" target="_blank" rel="noopener noreferrer">Open source ${icon('ExternalLink')}</a>` : ''}</div>` : ''}${sourceItems.length ? sourceItems.map(item => button(item.source.title || 'Source', 'source:' + item.key, 'FileText')).join('') : '<p>No sources for this conversation yet.</p>'}</aside>` : '';
    const sources = view.phone && sourceItems.length ? button('Sources', 'evidence', 'PanelRight', '', false, 'data-source-trigger="toolbar"') : '';
    return `<div class="chat-layout${inspector ? ' with-drawer' : ''}"><main><div><h2>${escape(view.thread.title || 'Conversation')}</h2><small>${escape(view.workspace.name)}${view.thread.updated_at ? ' · ' + date(view.thread.updated_at) : ''}</small></div><div class="transcript" aria-label="Messages"><div class="message-list">${messages}${sources}${view.streaming && !view.messages.at(-1)?.content ? '<p role="status">Checking workspace sources…</p>' : ''}${view.chatError ? notice('Couldn’t complete the response', view.chatError, 'error') + button('Retry', 'chat-retry', 'RefreshCw') : ''}</div></div>${composer(view, 'follow')}</main>${inspector}</div>`;
  }

  function records(view, model) {
    const actions = view.path === '/github' ? button('Open GitHub', 'github-open', 'ExternalLink', 'primary') : model.action ? button(model.action, 'create', 'Plus', 'primary') : '';
    const table = `<div class="table-wrap"><table><thead><tr>${model.columns.map(column => `<th scope="col">${escape(column)}</th>`).join('')}</tr></thead><tbody>${model.rows.map(item => `<tr><td>${item.route ? go(item.title, item.route, '', 'plain') : item.action ? button(item.title, item.action, '', 'plain') : escape(item.title)}</td>${item.cells.map((cell, index) => `<td>${index === (model.statusIndex ?? 0) ? badge(cell) : escape(cell)}</td>`).join('')}</tr>`).join('')}</tbody></table></div>`;
    const board = view.path === '/tasks' && view.board;
    const lanes = `<div class="board">${['To do', 'In progress', 'Blocked', 'Done'].map(label => {
      const cards = model.rows.filter(item => item.cells[0] === label);
      return `<section class="lane"><div class="row spread"><span class="row">${badge(label)}<small>${cards.length}</small></span>${button('Add task to ' + label, 'lane:' + label, 'Plus', 'plain', true)}</div>${cards.map(item => `<button type="button" class="card" data-action="nav:${escape(item.route)}"><strong>${escape(item.title)}</strong><small>${escape(item.cells[1])} · ${escape(item.cells[3])}</small></button>`).join('')}</section>`;
    }).join('')}</div>`;
    const modes = view.path === '/tasks' ? tools(button('List', 'layout:list', 'List', board ? 'plain' : 'selected'), button('Board', 'layout:board', 'LayoutGrid', board ? 'selected' : 'plain')) : '';
    return `<main class="content">${heading(labels[view.path], model.hint, actions)}${segments(model.tabs, view.tab || model.tabs[0])}<div class="row spread toolbar">${tools(button(view.filter || 'Filter', 'filter', 'Filter'), button(view.sort || 'Sort', 'sort', 'SlidersHorizontal'))}${modes}</div>${board ? lanes : model.rows.length ? table : state('Search', model.empty || 'No matching records', view.filter ? 'Clear filters or switch the selected view.' : '', view.filter ? button('Clear filters', 'clear-filter') : '')}</main>`;
  }

  function details(view, model) {
    const owner = model.properties.find(([label]) => label === 'Owner')?.[1];
    const updated = model.properties.find(([label]) => label === 'Updated')?.[1];
    const status = model.statusChoices?.length ? `<button type="button" class="plain status-control" aria-label="Change status" data-action="change-status">${badge(model.status)}</button>` : badge(model.status);
    return `<main class="content record-detail">${heading(model.title, `${model.type} · ${view.workspace.name}`)}<div class="row tabline">${status}${owner ? avatar(owner) + `<span>${escape(owner)}</span>` : ''}${updated && updated !== '—' ? `<small>Updated ${escape(updated)}</small>` : ''}</div><div class="detail"><section class="stack">${model.sections.map(([title, text]) => `<div><h2>${escape(title)}</h2><p>${escape(text || '—')}</p></div>`).join('')}${model.related.length ? tools(...model.related.map(item => go(item.title, item.route, item.icon))) : ''}</section><aside class="card properties"><h3>Properties</h3><dl>${model.properties.map(([label, value]) => `<div><dt>${escape(label)}</dt><dd>${escape(value || '—')}</dd></div>`).join('')}</dl></aside></div></main>`;
  }

  function discussions(view) {
    return `<div class="discussion"><aside><h2>Discussions</h2>${segments(['All', 'Unread'], view.tab || 'All')}<div class="stack">${view.channels.map(channel => `<button type="button" class="channel ${channel.id === view.channel?.id ? 'selected' : 'plain'}" data-action="nav:/conversations?id=${escape(encodeURIComponent(channel.id))}"><strong>${escape(channel.name)}</strong><small>${escape(channel.last_message_author_name || '')}${channel.last_message_author_name && channel.last_message_at ? ' · ' : ''}${channel.last_message_at ? date(channel.last_message_at) : escape(channel.purpose || '')}</small></button>`).join('')}</div></aside><section class="content">${heading(view.channel?.name || 'Discussions', view.workspace.name + (view.channel ? ` · ${view.messages.length} ${view.messages.length === 1 ? 'reply' : 'replies'}` : ''))}${view.channel ? `<div class="transcript">${view.messages.map(message => `<article class="row">${avatar(message.author_name)}<div><strong>${escape(message.author_name || 'Workspace member')}</strong> <small>${time(message.created_at)}</small><p>${escape(message.content)}</p></div></article>`).join('') || '<p>No messages yet.</p>'}</div>${composer(view, 'reply')}` : state('MessagesSquare', 'No discussions yet', 'Start a conversation with your workspace.')}</section></div>`;
  }

  function search(view) {
    return `<main class="content">${heading(`Search ${view.workspace.name}`, 'Find discussions, records, and source material in this workspace.')}<div class="search-input">${icon('Search')}<input id="search" type="search" aria-label="Search workspace" placeholder="Search workspace" value="${escape(view.query)}"></div>${segments(['All results', 'Discussions', 'Decisions', 'Tasks', 'Sources'], view.tab || 'All results')}${tools(button(view.filter || 'Type', 'filter', 'Filter'), button(view.period || 'Any time', 'period', 'Calendar'))}<div id="search-results" class="search-results" aria-live="polite"></div></main>`;
  }

  function searchResults(view, results, pending, error) {
    if (error) return state('Search', 'Search is unavailable', error, button('Retry', 'search-retry'));
    if (pending) return '<p role="status">Searching…</p>';
    if (!results.length) return state('Search', view.query ? `No results for “${view.query}”` : 'Search this workspace', view.query ? 'Try another query or clear your filters.' : '', view.filter ? button('Clear filters', 'clear-filter') : '');
    return `<div class="card record-list">${results.map(item => row(item.title, item.preview || item.context, '', 'nav:' + item.route, tools(badge(item.label), `<small>${date(item.updated_at || item.created_at)}</small>`))).join('')}</div>`;
  }

  function inbox(view) {
    const update = view.appUpdate ? `<div class="card record-list">${row(`Omnix ${view.appUpdate} is available`, 'App update', 'Download', 'app-update')}</div>` : '';
    const markAll = button(view.markReadPending ? 'Marking…' : 'Mark all read', 'mark-read', 'Check', '', false, view.unread && !view.markReadPending ? '' : 'disabled');
    return `<main class="content inbox">${heading('Inbox', 'Review mentions, invitations, and workspace activity.', markAll)}${update}${segments(['All activity', 'Unread', 'Mentions'], view.tab || 'All activity')}${view.inbox.length ? `<div class="card record-list">${view.inbox.map(item => row(item.title, item.subtitle, '', item.action, `<small>${date(item.updated)}</small>`, item.unread ? 'unread' : '')).join('')}</div>` : state('Inbox', 'You’re caught up', 'There’s no unread activity.', button('All activity', 'tab:All activity'))}</main>`;
  }

  function workspaces(view) {
    return `<main class="content">${heading('Workspaces', 'Choose where to work or manage an existing workspace.', button('Create workspace', 'create', 'Plus', 'primary'))}<div class="card record-list">${view.workspaces.map(item => row(item.name, item.organization, 'Folder', 'workspace:' + item.id, item.id === view.workspace?.id ? badge('Current workspace') : '')).join('')}</div></main>`;
  }

  function integrations(view) {
    const integration = (name, text, graphic, status, action) => `<div class="card row spread"><div class="row"><span class="icon-bubble">${icon(graphic)}</span><div><h3>${name}</h3><p>${text}</p></div></div>${tools(badge(status), action)}</div>`;
    const github = view.github;
    return `<main class="content">${heading('Integrations', 'Connect services that provide context for this workspace.')}<div class="stack">${integration('GitHub', 'Sync repositories and review linked issues.', 'Github', github?.connected ? 'Connected' : 'Available', github?.connected ? go('GitHub issues', '/github') : button('Connect GitHub', 'github-connect', 'Plus'))}${integration('Slack', 'Get Omnix workspace updates in Slack.', 'MessagesSquare', 'Available', button('Connect Slack', 'slack-connect', 'Plus'))}</div>${github?.last_sync_status === 'failed' ? notice('GitHub sync needs attention', 'The latest sync for this repository failed. Reconnect or retry from the integration.', 'warn') + button('Retry sync', 'github-sync', 'RefreshCw') : ''}</main>`;
  }

  function analytics(view) {
    const metrics = [['AI conversations', view.stats.conversations], ['Decisions added', view.stats.decisions], ['Tasks completed', view.stats.tasks]];
    const step = Math.max(1, Math.ceil(Math.max(1, ...view.weeks.map(item => item.total)) / 2));
    const max = step * 3;
    return `<main class="content analytics">${heading('Analytics', `Review activity in ${view.workspace.name} over the ${view.period.toLowerCase()}.`, button(view.period, 'period', 'Calendar'))}<div class="metrics">${metrics.map(([label, value]) => `<div class="metric"><small>${label}</small><strong>${value}</strong></div>`).join('')}</div><section class="card chart-card"><h2>Tasks completed by week</h2><div class="chart" aria-label="Tasks completed by week"><ol class="chart-scale" aria-hidden="true">${[3, 2, 1, 0].map(i => `<li>${i * step}</li>`).join('')}</ol><div class="chart-bars">${view.weeks.map(({ label, total }) => `<div class="chart-column"><div class="chart-bar" style="--bar-share:${total / max}"><strong>${total}</strong></div><small>${escape(label)}</small></div>`).join('')}</div></div></section></main>`;
  }

  return { escape, icon, button, go, tools, mark, avatar, heading, state, notice, badge, date, safeURL, profilePhoto, labels, groups, shell, composer, home, newChat, thread, records, details, discussions, search, searchResults, inbox, workspaces, integrations, analytics };
}
