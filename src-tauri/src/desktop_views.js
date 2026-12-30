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
  const dateFormat = new Intl.DateTimeFormat('en-US', { month: 'short', day: 'numeric' });
  const timeFormat = new Intl.DateTimeFormat(undefined, { hour: 'numeric', minute: '2-digit' });
  const date = value => value && !Number.isNaN(Date.parse(value)) ? dateFormat.format(new Date(value.length === 10 ? value + 'T12:00:00' : value)) : '—';
  const time = value => value && !Number.isNaN(Date.parse(value)) ? timeFormat.format(new Date(value)) : '';
  function safeURL(value) {
    if (typeof value !== 'string' || !value.trim()) return '';
    try {
      const url = new URL(value, location.origin);
      if (url.protocol === 'https:') return url.href;
    } catch { /* Unavailable links stay out of the view. */ }
    return '';
  }

  const profilePhoto = value => /^data:image\/(?:png|jpeg|webp);base64,/.test(value) ? value : safeURL(value);
  function authorPhoto(name, value) {
    const src = profilePhoto(value);
    return '<span class="author-photo">' + avatar(name) + (src ? '<img alt="" loading="lazy" referrerpolicy="no-referrer" src="' + escape(src) + '">' : '') + '</span>';
  }


  const groups = [
    ['', [['Home', '/dashboard', 'House'], ['New chat', '/chat', 'SquarePen'], ['Search', '/search', 'Search'], ['Inbox', '/notifications', 'Inbox']]],
    ['Workspace', [['Discussions', '/conversations', 'MessagesSquare'], ['Decisions', '/decisions', 'BookOpen'], ['Tasks', '/tasks', 'ListTodo'], ['Initiatives', '/initiatives', 'Flag']]],
    ['Resources', [['Sources', '/sources', 'FolderOpen'], ['Integrations', '/integrations', 'Plug'], ['Team', '/team', 'Users'], ['Analytics', '/analytics', 'ChartNoAxesColumn']]],
  ];
  const labels = Object.fromEntries(groups.flatMap(([, items]) => items.map(([label, path]) => [path, label])));
  Object.assign(labels, { '/history': 'Conversations', '/workspace': 'Workspaces', '/settings': 'Settings', '/github': 'GitHub' });

  // Keep the live navigation around a non-interactive, named loading region.
  const bar = (kind = '') => `<span class="sk-bar ${kind}" aria-hidden="true"></span>`;
  const skTitle = `<div class="sk-title">${bar('sk-heading')}${bar()}</div>`;
  const skTools = `<div class="tools">${bar('sk-chip').repeat(3)}</div>`;
  const skComposer = `<div class="composer sk-composer">${bar()}<div class="row spread">${bar('sk-chip')}${bar('sk-send')}</div></div>`;
  const skRow = `<div class="record-row row">${bar('sk-icon')}<div class="grow">${bar()}${bar('sk-meta')}</div>${bar('sk-tail')}</div>`;
  const skList = count => `<div class="card record-list">${skRow.repeat(count)}</div>`;
  const skeleton = (label, body, layout = '') =>
    `<div class="skeleton ${layout}" role="status" aria-label="Loading ${escape(label)}">${body}</div>`;
  const loadingList = label => skeleton(label, skList(3));

  function loadingPage(view, record) {
    const { path, phone } = view;
    const params = new URL(view.route, location.origin).searchParams;
    const start = path === '/chat' && !params.has('conversation');
    const label = path === '/chat' && !start ? 'conversation' : labels[path] || 'workspace';
    const page = (body, layout = 'content') => skeleton(label, body, layout);
    if (phone && (start || path === '/dashboard')) {
      const prompts = `<div class="row">${bar('sk-icon')}${bar()}</div>`.repeat(3);
      return page(`<div class="phone-body chat-welcome"><div class="welcome-copy">${mark}${bar('sk-heading')}</div><div class="prompt-list">${prompts}</div></div>${skComposer}`, 'phone-chat');
    }
    if (path === '/dashboard' || start) {
      const column = `<section>${bar('sk-section')}${skList(3)}</section>`;
      const columns = `<div class="two">${column.repeat(2)}</div>`;
      return page(skTitle + skComposer + skTools + (start ? '' : columns), start ? 'content chat-start' : 'content home');
    }
    if (path === '/chat' || (path === '/conversations' && (!phone || params.has('id')))) {
      const messages = `<div class="sk-messages">${skRow.repeat(3)}</div>`;
      if (path === '/conversations' && !phone) {
        return page(`<aside>${bar('sk-section')}${skList(5)}</aside><section class="content">${skTitle}${messages}${skComposer}</section>`, 'discussion');
      }
      return page(`<main>${skTitle}${messages}${skComposer}</main>`, 'chat-layout');
    }
    if (path === '/analytics') {
      if (phone) return page(skTitle + skTools + bar('sk-chart') + skList(3));
      const metric = `<div class="metric">${bar()}${bar('sk-heading')}</div>`;
      return page(skTitle + `<div class="metrics">${metric.repeat(3)}</div>` + bar('sk-chart'));
    }
    if (record?.resource && params.has('id')) {
      return page(skTitle + skTools + `<div class="detail"><div class="stack">${skTitle.repeat(2)}</div>${skList(3)}</div>`, 'content record-detail');
    }
    if (record && !phone) {
      const cells = tag => `<tr>${`<${tag}>${bar()}</${tag}>`.repeat(record.columns.length)}</tr>`;
      const table = `<div class="table-wrap" aria-hidden="true"><table><thead>${cells('th')}</thead><tbody>${cells('td').repeat(6)}</tbody></table></div>`;
      return page(skTitle + skTools + `<div class="toolbar row spread">${bar('sk-chip').repeat(2)}</div>` + table);
    }
    if (path === '/search' && phone) return page(bar('sk-field') + skList(4));
    if (path === '/integrations') return page(skTitle + `<div class="stack">${skList(1).repeat(2)}</div>`);
    const field = ['/search', '/conversations'].includes(path) ? bar('sk-field') : '';
    return page(skTitle + field + skTools + skList(6));
  }

  function shell(view, body) {
    const { path, workspace, profile, recents, unread, collapsed } = view;
    const name = profile?.display_name || profile?.username || 'Settings';
    const nav = groups.map(([label, items], index) => [label, index === 0 && view.sparkAvailable ? [...items, ['Spark', '', 'Spark']] : items]);
    nav.push(['Recent chats', recents.map(chat => [chat.title || 'Untitled conversation', '/chat?conversation=' + encodeURIComponent(chat.id), 'History'])]);
    const rail = nav.filter(([, items]) => items.length).map(([label, items]) => `<nav class="nav${label === 'Recent chats' ? ' recent' : ''}" aria-label="${label || 'Main navigation'}">${label ? `<h3>${label}</h3>` : ''}${items.map(([title, route, symbol]) => {
      if (!route) return `<button type="button" class="plain" data-action="spark-open" aria-label="Spark" title="Spark" ${view.sparkOpening ? 'disabled aria-busy="true"' : ''}>${icon(symbol)}<span>Spark</span></button>`;
      const active = route.includes('?') ? !view.thread && route === view.route :
        route === path || (path === '/github' && route === '/integrations');
      const copy = title === 'Inbox' && unread ? `${title} · ${unread}` : title;
      return `<button type="button" class="plain" data-action="nav:${escape(route)}" aria-label="${escape(title)}" title="${escape(title)}" ${active ? 'aria-current="page"' : ''}>${icon(symbol)}<span>${escape(copy)}</span></button>`;
    }).join('')}</nav>`).join('');
    const selector = `<button type="button" class="workspaceButton" aria-label="Switch workspace" data-action="switch" aria-haspopup="dialog">${mark}<span class="workspace-copy"><strong>${escape(workspace?.name || 'Choose a workspace')}</strong>${workspace?.organization ? `<small>${escape(workspace.organization)}</small>` : ''}</span>${icon('ChevronsUpDown')}</button>`;
    const photo = profilePhoto(profile?.avatar_url);
    const footer = `<button type="button" class="profile-button plain" aria-label="Settings" data-action="nav:/settings">${photo ? `<img src="${escape(photo)}" alt="" class="avatar">` : avatar(name)}<span class="grow">${escape(name)}</span>${icon('Settings')}</button>`;
    const title = view.thread?.title || labels[path] || 'Home';
    const topbar = path === '/dashboard' ? go('Search', '/search', 'Search') : path === '/chat' && view.thread ? tools(button(view.evidence ? 'Hide sources' : 'Sources', 'evidence', 'PanelRight'), button('Conversation options', 'chat-options', 'MoreHorizontal', 'plain', true)) : path === '/chat' ? go('Conversations', '/history', 'History') : path === '/conversations' ? button('New discussion', 'create', 'Plus', 'primary') : view.details ? tools(button('Edit', 'edit', 'SquarePen'), button('Record options', 'record-options', 'MoreHorizontal', 'plain', true)) : '';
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

  function attachmentButtons(files) {
    return files.map((file, index) => button(file.name, 'detach:' + index, 'X', 'plain')).join('');
  }

  function composer(view, mode = 'new') {
    const files = '<div class="file-strip"' + (view.attachments.length ? '' : ' hidden') + '>' + attachmentButtons(view.attachments) + '</div>';
    const picker = '<input type="file" id="attach" hidden><span class="visually-hidden" role="status" id="attachment-count"></span>';
    const mention = button('@', 'mention-start', '', 'plain mention-start', false, 'aria-label="Mention a teammate" title="Mention a teammate"');
    const title = view.phone && mode === 'reply' ? (view.threadRoot ? 'Reply in thread' : 'Message #' + view.channel.name) : mode === 'reply' ? `Reply to ${view.channel?.name || 'discussion'}…` : mode === 'follow' ? 'Ask a follow-up…' : `Ask about ${view.workspace?.name || 'your workspace'}…`;
    if (view.phone) {
      const send = view.streaming ? button('Stop', 'stop', 'X', 'primary', true) : `<button type="submit" class="primary icon" aria-label="Send" ${view.draft.trim() && !view.busy ? '' : 'disabled'}>${icon('ArrowUp')}</button>`;
      const modePicker = mode === 'reply' ? '' : button(view.modeLabel || 'Auto', 'model', 'ChevronDown', 'plain answer-mode');
      return `<div class="mobile-composer"><form id="composer">
        ${files}
        <textarea id="draft" rows="1" aria-label="${escape(title)}" placeholder="${escape(title)}" maxlength="${mode === 'reply' ? 6000 : 12000}">${escape(view.draft)}</textarea>
        <div class="row">${button('Attach file', 'attach', 'Plus', 'plain', true)}${mention}${modePicker}${send}</div>
        ${picker}
      </form></div>`;
    }
    return `<form class="composer" id="composer"><textarea id="draft" aria-label="${escape(title)}" placeholder="${escape(title)}" maxlength="12000">${escape(view.draft)}</textarea><div class="row spread">${tools(button('Attach file', 'attach', 'Paperclip', 'plain', true), mention, mode === 'reply' ? '' : button(view.contextLabel || 'Workspace context', 'context', 'Folder', 'plain') + button(view.modeLabel || 'Auto', 'model', '', 'plain'), files)}${view.streaming ? button('Stop', 'stop', 'X') : `<button type="submit" class="primary" ${view.draft.trim() && !view.busy ? '' : 'disabled'}>${icon('ArrowUp')}Send</button>`}</div>${picker}</form>`;
  }

  const starters = () => tools(button('Summarize release readiness', 'starter'), go('Find a past decision', '/decisions'), go('Review open action items', '/tasks'));
  function home(view, loading = false) {
    const section = (title, items, empty) => {
      const rows = items.map(item => row(item.title, item.subtitle, item.icon, 'nav:' + item.route)).join('');
      const body = rows ? `<div class="card record-list">${rows}</div>` : loading ? loadingList(title) : `<p>${empty}</p>`;
      return `<section><h2>${title}</h2>${body}</section>`;
    };
    return `<main class="content home">${heading(`${view.workspace.name} workspace`, 'Pick up a conversation, ask a question, or review what needs your attention.')}${composer(view)}${starters()}<div class="two">${section('Continue working', view.work, 'No recent work yet.')}${section('Needs attention', view.attention, 'You’re caught up.')}</div></main>`;
  }

  function newChat(view) {
    if (view.phone) return `<div class="phone-chat"><main class="content phone-body">${heading('New chat', `Ask a question about ${view.workspace.name} or attach a file.`)}${view.chatError ? notice('Couldn’t complete the response', view.chatError, 'error') + button('Retry', 'chat-retry', 'RefreshCw') : ''}</main>${composer(view)}</div>`;
    return `<main class="content chat-start">${heading('What are you working on?', `Ask a question about ${view.workspace.name} or attach a file to add context.`)}${composer(view)}${starters()}${view.chatError ? notice('Couldn’t complete the response', view.chatError, 'error') : ''}</main>`;
  }

  function textBody(value) {
    return escape(value).replace(/\*\*([^*\n]+)\*\*/g, '<strong>$1</strong>');
  }

  function answerBody(message, index) {
    return textBody(message.content).replace(/\[([SW]\d{1,4})\]/g, (citation, label) => {
      const position = message.sources?.findIndex(source => source.label === label) ?? -1;
      const fallback = label[0] === 'S' ? Number(label.slice(1)) - 1 : -1;
      const source = position >= 0 ? position : fallback;
      return source >= 0 && source < (message.sources?.length || 0)
        ? button(String(source + 1), `source:${index}:${source}`, '', 'selected citation') : citation;
    });
  }

  function thread(view) {
    const sourceItems = view.messages.flatMap((message, index) => (message.sources || []).map((source, position) => ({ source, key: `${index}:${position}` })));
    const messages = view.messages.map((message, index) => message.role === 'user'
      ? `<p class="bubble">${textBody(message.content)}</p>`
      : `<article class="message"><div class="row">${mark}<strong>Omnix</strong><small>${time(message.created_at)}</small></div>${message.content ? `<div class="answer">${answerBody(message, index)}</div>` : ''}${message.sources?.length ? tools(...message.sources.map((source, position) => button(source.title || 'Source ' + (position + 1), `source:${index}:${position}`, 'FileText'))) : ''}</article>`).join('');
    const selected = sourceItems.find(item => item.key === view.evidence)?.source || sourceItems.at(-1)?.source;
    const sourceLink = selected && safeURL(selected.url);
    const inspector = view.evidence ? `<aside class="inspector" aria-label="Sources"><div class="row spread"><h2>Sources</h2>${button('Close sources', 'evidence', 'X', 'plain', true)}</div>${segments(['Evidence', 'All sources'], view.sourceTab)}${view.sourceTab === 'Evidence' && selected ? `<div class="card"><h3>${escape(selected.title || 'Source')}</h3><p>${escape(selected.excerpt || selected.snippet || selected.quote || selected.content || '')}</p>${sourceLink ? `<a href="${escape(sourceLink)}" target="_blank" rel="noopener noreferrer">Open source ${icon('ExternalLink')}</a>` : ''}</div>` : ''}${sourceItems.length ? sourceItems.map(item => button(item.source.title || 'Source', 'source:' + item.key, 'FileText')).join('') : '<p>No sources for this conversation yet.</p>'}</aside>` : '';
    const sources = view.phone && sourceItems.length ? button('Sources', 'evidence', 'PanelRight') : '';
    return `<div class="chat-layout${inspector ? ' with-drawer' : ''}"><main><div><h2>${escape(view.thread.title || 'Conversation')}</h2><small>${escape(view.workspace.name)}${view.thread.updated_at ? ' · ' + date(view.thread.updated_at) : ''}</small></div><div class="transcript" aria-label="Messages"><div class="message-list">${messages}${sources}${view.streaming && !view.messages.at(-1)?.content ? '<p role="status">Checking workspace sources…</p>' : ''}${view.chatError ? notice('Couldn’t complete the response', view.chatError, 'error') + button('Retry', 'chat-retry', 'RefreshCw') : ''}</div></div>${composer(view, 'follow')}</main>${inspector}</div>`;
  }

  function githubResults(view, model) {
    const issues = view.tab === 'Issues';
    if (issues && view.issueError) return state('CircleAlert', 'Couldn’t load issues', view.issueError, button('Try again', 'reload-page'));
    if (issues && view.loadingIssues) return loadingList('Issues');
    if (!model.rows.length) {
      const filtered = view.githubQuery || view.filter;
      return state('Github', model.empty, filtered ? 'Try another title, number or author.' : model.hint,
        filtered ? button('Clear filters', 'clear-filter') : '');
    }
    const columns = issues ? [...model.columns, 'Workspace'] : model.columns;
    const rows = model.rows.map(({ item, title, cells }) => {
      const number = item.issue_number || item.number;
      const url = `https://github.com/${view.github.repository_full_name}/${issues ? 'issues' : 'pull'}/${number}`;
      const description = issues && item.body ? `<p>${escape(item.body.slice(0, 240))}</p>` : '';
      const tags = issues && item.labels?.length ? tools(...item.labels.map(label => badge(label.name))) : '';
      const links = (item.links || []).filter(link => ['task','decision','initiative'].includes(link.linked_type));
      const linked = links.map(link => go('Linked ' + link.linked_type, `/${link.linked_type}s?id=${encodeURIComponent(link.linked_id)}`, '', 'plain')).join('');
      const link = issues && item.id ? button('Link record', 'github-link:' + item.id, '', '', false, `aria-label="Link record to issue #${escape(number)}"`) : '';
      return `<tr>
        <td>${button(title, 'external:' + url, '', 'plain')}${tags}${description}</td>
        <td>${badge(cells[0])}</td><td>${escape(cells[1])}</td><td>${escape(cells[2])}</td>
        ${issues ? '<td>' + tools(linked, link) + '</td>' : ''}
      </tr>`;
    }).join('');
    const pager = model.pages > 1 ? tools(
      button('Previous','github-page:' + (model.page - 1),'','',false,model.page === 1 ? 'disabled' : ''),
      button('Next','github-page:' + (model.page + 1),'','',false,model.page === model.pages ? 'disabled' : '')) : '';
    return `<div class="table-wrap"><table><thead><tr>${columns.map(column => `<th scope="col">${column}</th>`).join('')}</tr></thead><tbody>${rows}</tbody></table></div>
      <div class="row spread toolbar"><small role="status">${model.total} ${model.total === 1 ? 'result' : 'results'} · Page ${model.page} of ${model.pages}</small>${pager}</div>`;
  }

  function githubRecords(view, model) {
    const actions = view.github?.repository_full_name ? tools(
      view.github.can_sync ? button('Sync repository','github-sync','RefreshCw') : '',
      button('Open GitHub', 'github-open', 'ExternalLink', 'primary')) : go('Integrations','/integrations','Plug');
    const controls = view.github?.repository_full_name ? `${segments(model.tabs, view.tab)}
      <div class="row spread toolbar github-tools">
        <input id="github-query" type="search" aria-label="Search ${escape(view.tab.toLowerCase())}" placeholder="Search by title, number or author" value="${escape(view.githubQuery)}">
        ${tools(button(view.filter || 'Filter', 'filter', 'Filter'), button(view.sort || 'Sort', 'sort', 'SlidersHorizontal'))}
      </div>` : '';
    return `<main class="content">${heading('GitHub', model.hint, actions)}${controls}
      <div id="github-results" tabindex="-1">${githubResults(view, model)}</div></main>`;
  }

  function records(view, model) {
    if (view.path === '/github') return githubRecords(view, model);
    const actions = model.action ? button(model.action, 'create', 'Plus', 'primary') : '';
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
    return `<div class="discussion"><aside><h2>Discussions</h2>${segments(['All', 'Unread'], view.tab || 'All')}<div class="stack">${view.channels.map(channel => `<button type="button" class="channel ${channel.id === view.channel?.id ? 'selected' : 'plain'}" data-action="nav:/conversations?id=${escape(encodeURIComponent(channel.id))}"><strong>${escape(channel.name)}</strong><small>${escape(channel.last_message_author_name || '')}${channel.last_message_author_name && channel.last_message_at ? ' · ' : ''}${channel.last_message_at ? date(channel.last_message_at) : escape(channel.purpose || '')}</small></button>`).join('')}</div></aside><section class="content">${heading(view.channel?.name || 'Discussions', view.workspace.name + (view.channel ? ` · ${view.messages.length} ${view.messages.length === 1 ? 'reply' : 'replies'}` : ''))}${view.channel ? `<div class="transcript">${view.messages.map(message => `<article class="row">${authorPhoto(message.author_name, message.author_avatar_url || (message.author_user_id === view.user && view.profile?.avatar_url))}<div><strong>${escape(message.author_name || 'Workspace member')}</strong> <small>${time(message.created_at)}</small><p>${escape(message.content)}</p></div></article>`).join('') || '<p>No messages yet.</p>'}</div>${composer(view, 'reply')}` : state('MessagesSquare', 'No discussions yet', 'Start a conversation with your workspace.')}</section></div>`;
  }

  function search(view) {
    return `<main class="content">${heading(`Search ${view.workspace.name}`, 'Find discussions, records, and source material in this workspace.')}<div class="search-input">${icon('Search')}<input id="search" type="search" aria-label="Search workspace" placeholder="Search workspace" value="${escape(view.query)}"></div>${segments(['All results', 'Discussions', 'Decisions', 'Tasks', 'Sources'], view.tab || 'All results')}${tools(button(view.filter || 'Type', 'filter', 'Filter'), button(view.period || 'Any time', 'period', 'Calendar'))}<div id="search-results" class="search-results" aria-live="polite"></div></main>`;
  }

  function searchResults(view, results, pending, error) {
    if (error) return state('Search', 'Search is unavailable', error, button('Retry', 'search-retry'));
    if (pending) return loadingList('search results');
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

  function providerInfo(view, key) {
    const connection = view[key];
    const github = key === 'github';
    const name = github ? 'GitHub' : 'Slack';
    const graphic = github ? 'Github' : 'MessagesSquare';
    if (connection?.error) return { name, graphic, text:connection.error, status:'Unavailable', action:'integration-refresh', label:'Retry' };
    if (connection?.configured === false) return {name, graphic, text:'Ask your server administrator to configure ' + name + ' OAuth.', status:'Setup required'};
    if (connection?.confirmation) return {name, graphic, text:connection.team + ' · ' + connection.channel, status:'Pending', action:'slack-confirm', label:'Confirm channel'};
    if (connection?.connected) {
      const text = github ? (connection.repository_full_name || connection.github_login) : [connection.team,connection.channel].filter(Boolean).join(' · ');
      return {name,graphic,text,status:'Connected',action:github ? (connection.repository_full_name ? 'nav:/github' : '') : connection.can_disconnect ? 'slack-manage' : '',label:github ? 'View GitHub' : 'Disconnect Slack'};
    }
    if (connection?.can_connect === false) return {name, graphic, text:'Ask a workspace manager to connect ' + name + '.', status:'Not connected'};
    return { name, graphic, text:github ? 'Connect one repository for pull requests and issues. GitHub requests read and write access to repositories.' : 'Get task and decision updates in a Slack channel.',
      status:'Available', action:key + '-connect', label:'Connect ' + name };
  }

  function githubActions(view) {
    return (view.github?.can_sync ? button(view.github.repository_full_name ? 'Sync repository' : 'Choose repository','github-sync','RefreshCw') : '') +
      (view.github?.can_disconnect ? button('Disconnect GitHub','github-disconnect') : '');
  }

  function integrations(view) {
    const rows = ['github','slack'].map(key => {
      const {name,graphic,text,status,action,label} = providerInfo(view,key);
      return '<div class="card row spread"><div class="row"><span class="icon-bubble">' + icon(graphic) +
        '</span><div><h3>' + name + '</h3><p>' + escape(text) + '</p></div></div>' +
        tools(badge(status), action ? button(label,action) : '', key === 'github' ? githubActions(view) : '') + '</div>';
    });
    return '<main class="content providers">' + heading('Integrations','Use the same Omnix account in your browser, then return here.',
      button('Refresh connections','integration-refresh','RefreshCw')) + '<div class="stack">' + rows.join('') + '</div></main>';
  }

  function analytics(view) {
    const metrics = [['AI conversations', view.stats.conversations], ['Decisions added', view.stats.decisions], ['Tasks completed', view.stats.tasks]];
    const step = Math.max(1, Math.ceil(Math.max(1, ...view.weeks.map(item => item.total)) / 2));
    const max = step * 3;
    return `<main class="content analytics">${heading('Analytics', `Review activity in ${view.workspace.name} over the ${view.period.toLowerCase()}.`, button(view.period, 'period', 'Calendar'))}<div class="metrics">${metrics.map(([label, value]) => `<div class="metric"><small>${label}</small><strong>${value}</strong></div>`).join('')}</div><section class="card chart-card"><h2>Tasks completed by week</h2><div class="chart" aria-label="Tasks completed by week"><ol class="chart-scale" aria-hidden="true">${[3, 2, 1, 0].map(i => `<li>${i * step}</li>`).join('')}</ol><div class="chart-bars">${view.weeks.map(({ label, total }) => `<div class="chart-column"><div class="chart-bar" style="--bar-share:${total / max}"><strong>${total}</strong></div><small>${escape(label)}</small></div>`).join('')}</div></div></section></main>`;
  }

  return { escape, icon, button, go, tools, mark, avatar, heading, state, notice, badge, date, time, safeURL, profilePhoto, authorPhoto, labels, groups, shell, loadingPage, loadingList, attachmentButtons, composer, home, newChat, answerBody, thread, records, githubResults, details, discussions, search, searchResults, inbox, workspaces, integrations, providerInfo, githubActions, analytics };
}
