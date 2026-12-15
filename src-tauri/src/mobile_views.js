function mobileViews(icons) {
  const base = desktopViews(icons);
  const { escape, icon, button, go, tools, mark, avatar, profilePhoto, heading, badge, state, date } = base;
  const destinations = [
    ['Decisions', '/decisions', 'BookOpen'], ['Tasks', '/tasks', 'ListTodo'],
    ['Initiatives', '/initiatives', 'Flag'], ['Discussions', '/conversations', 'MessagesSquare'],
    ['Sources', '/sources', 'FolderOpen'], ['Integrations', '/integrations', 'Plug'],
    ['Team', '/team', 'Users'], ['Analytics', '/analytics', 'ChartNoAxesColumn'],
  ];
  const labels = { ...base.labels, '/more': 'Workspace tools' };
  const content = body => '<main class="content phone-body">' + body + '</main>';
  const card = rows => '<div class="card record-list">' + rows.join('') + '</div>';
  function row(title, description, graphic, action, accessory = '', extra = '') {
    if (!action) return `<div class="record-row mobile-static-row">${rowContents()}</div>`;
    return `<button type="button" class="record-row${extra ? ' ' + extra : ''}" data-action="${escape(action)}">${rowContents()}</button>`;
    function rowContents() {
      return `<span class="icon-bubble">${icon(graphic)}</span><span class="grow"><strong>${escape(title)}</strong>${description ? '<small>' + escape(description) + '</small>' : ''}</span>${accessory || (action ? icon('ChevronRight') : '')}`;
    }
  }

  function shell(view, body) {
    const start = view.path === '/dashboard' || (view.path === '/chat' && !view.thread);
    const left = start ? button('Open menu', 'drawer', 'Menu', 'plain', true, 'aria-haspopup="dialog"')
      : button('Back', 'mobile-back', 'ChevronLeft', 'plain', true);
    const name = escape(view.workspace?.name || 'Workspaces');
    const discussing = view.path === '/conversations';
    const center = discussing && view.channel
      ? '<span class="route-name channel-title">' + (view.threadRoot ? 'Thread' : '# ' + escape(view.channel.name)) + '</span>'
      : start
      ? `<button type="button" class="plain phone-workspace" data-action="switch" aria-haspopup="dialog" aria-label="Switch workspace: ${name}"><span class="workspace-name">${name}</span>${icon('ChevronDown')}</button>`
      : `<span class="route-name">${escape(view.thread?.title || view.channel?.name || labels[view.path])}</span>`;
    const action = start ? button('Omux', 'mobile-control', 'Terminal', 'control-link')
      : discussing ? button('Open menu','drawer','Menu','plain',true)
      : view.path === '/decisions' && view.details ? button('Copy link','record-action:Copy link','Link','plain',true)
      : view.path === '/analytics' || view.path === '/decisions' ? button('Open menu','drawer','Menu','plain',true)
      : go('New chat', '/chat', 'SquarePen', 'plain', true);
    return `<div class="phone"><header class="topbar">${left}${center}${action}</header>${view.offlineCache ? '<p class="offline-cache" role="status">Offline · Showing saved content</p>' : ''}<div class="viewport">${body}</div></div>`;
  }

  function recentChats(view) {
    return view.recents.map(item => go(item.title || 'Untitled chat', '/chat?conversation=' + encodeURIComponent(item.id), '', 'plain')).join('');
  }

  function photoBadge(name, value) {
    const url = profilePhoto(value);
    return '<span class="mobile-photo">' + avatar(name) + (url ? '<img alt="" referrerpolicy="no-referrer" src="' + escape(url) + '">' : '') + '</span>';
  }

  function profileIdentity(view) {
    const name = view.profile?.display_name || view.profile?.username || 'Profile';
    return photoBadge(name, view.profile?.avatar_url) + '<span class="grow">' + escape(name) + '</span>' + icon('Settings');
  }

  function drawer(view) {
    return `<nav aria-label="Workspace navigation">
      ${go('New chat', '/chat', 'SquarePen', 'plain')}
      ${go('Search', '/search', 'Search', 'plain')}
      ${go('Inbox', '/notifications', 'Inbox', 'plain')}
      ${go('Discussions', '/conversations', 'MessagesSquare', 'plain')}
      ${go('Decisions', '/decisions', 'BookOpen', 'plain')}
      ${go('Workspace tools', '/more', 'LayoutGrid', 'plain')}
      ${button('Omux', 'mobile-control', 'Terminal', 'plain')}
      <div class="recent-heading"><h3>Recent chats</h3>${go('View all', '/history', '', 'plain')}</div>
      <div id="recent-chats">${recentChats(view)}</div>
    </nav><footer>
      ${view.appUpdate ? button('App update available', 'app-update', 'Download', 'plain') : ''}
      <button class="plain phone-profile" data-action="nav:/settings">${profileIdentity(view)}</button>
    </footer>`;
  }

  function home(view) {
    const prompts = [
      ['ListTodo', 'What needs my attention?'],
      ['BookOpen', 'Summarize recent decisions'],
      ['SquarePen', 'Draft a team update'],
    ];
    const suggestions = prompts.map(([graphic, prompt]) => button(prompt, 'prompt:' + prompt, graphic, 'plain')).join('');
    const error = view.chatError ? `<div class="notice error" role="alert">${escape(view.chatError)}${button('Retry', 'chat-retry', 'RefreshCw')}</div>` : '';
    return `<main class="phone-chat"><div class="phone-body chat-welcome">
      <div class="welcome-copy">${mark}<h1>How can I help?</h1></div>
      ${error || '<div class="prompt-list">' + suggestions + '</div>'}
      </div>${base.composer(view)}</main>`;
  }

  function more() {
    const group = entries => card(entries.map(([name, path, graphic]) => row(name, '', graphic, 'nav:' + path)));
    return content('<h2>Work</h2>' + group(destinations.slice(0, 4)) +
      '<h2>Resources</h2>' + group(destinations.slice(4)) +
      '<h2>Account</h2>' + card([row('Manage workspaces', '', 'Folder', 'nav:/workspace'),
        row('Settings', '', 'Settings', 'nav:/settings'), row('App updates', '', 'Download', 'app-update')]));
  }

  const author = item => item.creator_name || item.owner_name || 'Workspace member';
  const stamp = item => new Date(item.created_at || item.updated_at);
  function person(item) {
    const name = author(item);
    const when = stamp(item);
    const index = Array.from(name).reduce((sum, char) => sum + char.codePointAt(0), 0) % 5;
    const time = Number.isNaN(+when) ? '' : when.toLocaleTimeString([], { hour: 'numeric', minute: '2-digit' });
    return `<span class="person tone-${index}">${avatar(name)}<strong>${escape(name)}</strong><small>${escape(time)}</small></span>`;
  }

  function decisionFeed(view, model) {
    const query = view.query.toLowerCase().trim();
    const rows = model.rows.filter(({ item }) => !query || [author(item), item.title, item.description, item.decision_reason]
      .some(value => value?.toLowerCase().includes(query)));
    if (!view.sort || view.sort === 'Newest first') rows.sort((a,b) => (+stamp(b.item) || 0) - (+stamp(a.item) || 0));
    let lastDay;
    return rows.map(({item, cells, route}) => {
      const when = stamp(item);
      const day = Number.isNaN(+when) ? '' : when.toLocaleDateString([], {year:'numeric', month:'long', day:'numeric'});
      const separator = (!view.sort || view.sort === 'Newest first') && day && day !== lastDay;
      lastDay = day;
      return `${separator ? '<h2 class="day-rule">' + escape(day) + '</h2>' : ''}
        <button type="button" class="decision-post plain" data-action="nav:${escape(route)}">
          ${person(item)}
          <span class="post-body"><strong>${escape(item.title)}</strong>
          ${item.description ? '<span class="snippet">' + escape(item.description) + '</span>' : ''}
          <span class="post-meta">${badge(cells[0])}${item.linked_tasks?.length ? icon('ListTodo') + item.linked_tasks.length : ''}
          ${item.source_channel_id ? icon('MessagesSquare') : ''}${icon('ChevronRight')}</span></span>
        </button>`;
    }).join('') || (query || view.filter ? state('Search','No matching decisions','Try a different channel or search.',button('Show all','decision-reset'))
      : state('BookOpen','No decisions yet','Record a choice and the reasoning behind it.'));
  }

  function decisions(view, model) {
    const channels = ['', ...Object.keys(model.statusChoices)].map(key =>
      button(key || 'All', 'decision-channel:' + key, '', 'plain', false, 'aria-label="' + escape(key || 'All') + '" aria-pressed="' + (key === view.filter) + '"')).join('');
    return `<main class="decision-hub">
      <div class="channel-strip" role="group" aria-label="Decision channels">${channels}</div>
      <div class="decision-find"><label>${icon('Search')}<input id="decision-query" type="search" aria-label="Search decisions" placeholder="Search decisions" value="${escape(view.query)}"></label>
      ${button('Sort decisions','sort','SlidersHorizontal',view.sort ? 'selected' : 'plain',true)}</div>
      <div class="phone-body" id="decision-feed">${decisionFeed(view,model)}</div>
      <div class="decision-compose">${button('New decision','create','Plus','plain')}</div>
    </main>`;
  }

  function decisionDetail(view, item, model) {
    const links = model.related.map(link => go(link.title,link.route,link.icon,'plain'));
    if (item.source_channel_id) links.unshift(go('Open discussion','/conversations?id=' + encodeURIComponent(item.source_channel_id),'MessagesSquare','plain'));
    if (item.initiative?.id) links.push(go(item.initiative.title || 'Initiative','/initiatives?id=' + encodeURIComponent(item.initiative.id),'Flag','plain'));
    return content(`<article class="decision-detail">
      ${person(item)}<h1>${escape(model.title)}</h1>
      <div class="post-meta"><button type="button" class="plain" data-action="change-status" aria-label="Change status, ${escape(model.status)}">${badge(model.status)} ${icon('ChevronDown')}</button>
      <small>Updated ${escape(date(item.updated_at || item.created_at))}</small></div>
      ${model.sections.filter(([,text]) => text).map(([title,text]) => '<section><h2>' + escape(title) + '</h2><p>' + escape(text) + '</p></section>').join('')}
      ${links.length ? '<section><h2>Linked work</h2>'+links.join('')+'</section>' : ''}
    </article>`);
  }

  // Bucket by local calendar date so a daylight-saving change doesn't shift a record.
  function activityData(lists, days, now = new Date()) {
    const dayNumber = d => Date.UTC(d.getFullYear(), d.getMonth(), d.getDate()) / 86400000;
    const today = dayNumber(now);
    const width = days === 90 ? 10 : days === 30 ? 5 : 1;
    const dayLabel = offset => date(new Date(now.getFullYear(), now.getMonth(), now.getDate() + offset, 12).toISOString());
    const buckets = Array.from({length: days / width}, (_,index) => {
      const start = 1 - days + index * width;
      return { start: dayLabel(start), end: dayLabel(start + width - 1), counts: [0,0,0], total: 0 };
    });
    const metrics = ['AI conversations','Decisions added','Tasks completed'].map((label, i) => {
      const metric = {label, count:0, previous:0, missing:lists[i] == null};
      for (const item of lists[i] || []) {
        if (i === 2 && item.status !== 'complete') continue;
        const at = new Date((i === 2 ? item.completed_at || item.updated_at : item.created_at) || NaN);
        if (!Number.isFinite(+at) || at > now) continue;
        const age = today - dayNumber(at);
        if (age >= days * 2) continue;
        if (age >= days) { metric.previous++; continue; }
        const bucket = buckets[Math.floor((days - 1 - age) / width)];
        bucket.counts[i]++;
        bucket.total++;
        metric.count++;
      }
      return metric;
    });
    return { metrics, buckets, width, days, total: metrics.reduce((sum, item) => sum + item.count, 0) };
  }

  function analytics(view) {
    const { metrics, buckets, width, days, total } = view.activity;
    const tab = view.tab || 'Graph';
    const range = b => width === 1 ? b.start : b.start + ' – ' + b.end;
    const period = [7,30,90].map(n => button(n+' days','period-value:Last '+n+' days','','plain',false,'aria-pressed="'+(days === n)+'"')).join('');
    const modes = ['Graph','Pie','Numbers'].map(name => button(name,'activity-mode:'+name,'','plain',false,'aria-pressed="'+(tab === name)+'"')).join('');
    const selected = tab === 'Graph' && view.filter !== '' ? buckets[Number(view.filter)] : null;
    const peak = Math.max(1,...buckets.map(b => b.total));
    const value = selected ? selected.total : total;
    const partial = metrics.some(m => m.missing);
    const legend = metrics.map((m,i) => {
      const count = selected ? selected.counts[i] : m.count;
      const comparison = m.count - m.previous;
      if (tab === 'Numbers') {
        const difference = (comparison > 0 ? '+' : '') + comparison.toLocaleString();
        return `<li class="activity-comparison"><div><i class="series-${i}"></i>${m.label}</div>
          ${m.missing ? '<small>Unavailable</small>' : `<div><strong>${count.toLocaleString()}</strong><small>${m.previous.toLocaleString()} previously</small>
          <span class="delta">${difference}</span></div>`}</li>`;
      }
      const secondary = tab === 'Pie' && total ? Math.round(100 * count / total) + '%' : '';
      return `<li><i class="series-${i}"></i><span>${m.label}</span>${!m.missing && secondary ? '<small>'+secondary+'</small>' : ''}<strong>${m.missing ? '—' : count.toLocaleString()}</strong></li>`;
    }).join('');
    let plot = '';
    if (tab === 'Graph' && total) {
      const columns = buckets.map((b,index) => {
        const bars = b.counts.map((n,i) => '<span class="series-'+i+'" style="height:'+100*n/peak+'%"></span>').join('');
        return `<button type="button" aria-label="${escape(range(b))}, ${b.total} activities" aria-pressed="${selected === b}" data-action="activity-bucket:${index}"><span>${bars}</span></button>`;
      }).join('');
      plot = `<div class="activity-plot"><div class="axis"><small>${peak}</small><small>0</small></div>${columns}</div>
        <div class="activity-dates"><small>${buckets[0].start}</small><small>${width === 1 ? 'Daily' : width + '-day totals'}</small><small>${buckets.at(-1).end}</small></div>`;
    } else if (tab === 'Pie' && total) {
      const a = metrics[0].count * 100 / total;
      const b = (metrics[0].count + metrics[1].count) * 100 / total;
      plot = `<div class="activity-ring" aria-hidden="true" style="--a:${a}%;--b:${b}%"><span>${total.toLocaleString()}<small>Activities</small></span></div>`;
    }
    const dates = selected ? range(selected) : buckets[0].start + ' – ' + buckets.at(-1).end;
    return content(`<div class="activity">
      <div class="activity-scope">${escape(view.workspace.name)}</div>
      <div class="activity-switch" role="group" aria-label="Time range">${period}</div>
      ${partial ? '<div class="activity-warning" role="status">Some activity is unavailable.'+button('Retry','reload-page','RefreshCw','plain')+'</div>' : ''}
      <section class="activity-panel">
        <div class="activity-title"><h1>${partial ? 'Available activity' : 'Workspace activity'}</h1><small>${escape(dates)}</small></div>
        <div class="activity-switch" role="group" aria-label="Chart type">${modes}</div>
        ${tab !== 'Pie' || !total ? '<div class="activity-sum" aria-live="polite"><strong>'+value.toLocaleString()+'</strong> '+(value === 1 ? 'activity' : 'activities')+(selected ? button('Show total','activity-bucket:','','plain') : '')+'</div>' : ''}
        ${plot}
        ${!total ? '<p class="activity-hint">'+(partial ? 'No activity in the available data.' : 'No activity recorded for this period.')+'</p>' : ''}
        <ul class="activity-key">${legend}</ul>
        ${tab === 'Numbers' ? '<p class="activity-hint">Compared with the previous '+days+' days.</p>' : ''}
      </section>
    </div>`);
  }

  function switcher(view, choices) {
    return '<div class="segments view-options" role="group" aria-label="View">' +
      choices.map(([label,key]) => button(label, 'tab:' + key, '', '', false,
        'aria-pressed="' + ((view.tab || choices[0][1]) === key) + '"')).join('') + '</div>';
  }

  function initiativePanel(view, model) {
    const controls = switcher(view, [['List','List'],['Progress','Progress'],['Calendar','Calendar']]);
    if (view.tab === 'Progress') {
      const values = model.rows.map(({item,title,route,cells}) => {
        const total = item.momentum?.task_count ?? item.linked_tasks?.length ?? 0;
        const done = item.momentum?.complete_task_count ?? item.linked_tasks?.filter(t => t.status === 'complete').length ?? 0;
        return '<button type="button" class="progress-link" data-action="nav:' + escape(route) + '">' +
          '<strong>' + escape(title) + '</strong><small>' + escape(cells[0]) + ' · ' +
          (total ? escape(done + ' of ' + total + ' tasks complete') : 'No linked tasks') + '</small>' +
          (total ? '<progress aria-label="Tasks completed" max="' + escape(total) + '" value="' + escape(done) + '"></progress>' : '') + '</button>';
      });
      return controls + card(values);
    }
    if (view.tab !== 'Calendar') return controls;
    const now = new Date();
    const month = new Date(now.getFullYear(), now.getMonth() + Number(view.period || 0), 1);
    const prefix = month.getFullYear() + '-' + String(month.getMonth()+1).padStart(2,'0') + '-';
    const days = new Date(month.getFullYear(), month.getMonth()+1, 0).getDate();
    const dates = model.rows.filter(r => r.item.target_date?.startsWith(prefix))
      .sort((a,b) => a.item.target_date.localeCompare(b.item.target_date));
    const cells = Array.from({length:days}, (_,i) => {
      const iso = prefix + String(i+1).padStart(2,'0');
      const count = dates.filter(r => r.item.target_date === iso).length;
      return count ? button(String(i+1),'initiative-day:' + iso,'','has-target',false,
        'aria-pressed="' + (view.query === iso) + '" aria-label="' + iso + ', ' + count + ' due"') : '<span>' + (i+1) + '</span>';
    });
    const results = dates.filter(r => !view.query || r.item.target_date === view.query);
    const unscheduled = model.rows.filter(r => !r.item.target_date);
    return controls + '<div class="month-nav">' + button('Previous month','initiative-month:-1','ChevronLeft','plain',true) +
      '<strong>' + escape(month.toLocaleDateString(undefined,{month:'long',year:'numeric'})) + '</strong>' +
      button('Next month','initiative-month:1','ChevronRight','plain',true) + '</div>' +
      '<div class="month-grid">' + [...'SMTWTFS'].map(d => '<b>' + d + '</b>').join('') +
      '<span></span>'.repeat(month.getDay()) + cells.join('') + '</div>' +
      (view.query ? button('Show full month','initiative-day:', '', 'plain') : '') +
      (results.length ? card(results.map(r => row(r.title,'Due ' + date(r.item.target_date),'Flag','nav:' + r.route)))
        : '<p>No target dates this month.</p>') +
      (unscheduled.length && !view.query ? '<h3>No target date</h3>' + card(unscheduled.map(r => row(r.title,r.cells[0],'Flag','nav:' + r.route))) : '');
  }

  function teamMember(view, entry) {
    const {item, title} = entry;
    const roles = {founder:['Founder','red'],co_owner:['Operational Lead','gold'],team_lead:['Team Lead','blue'],
      sub_leader:['Operational Lead','gold'],sub_member:['Workspace member','gray'],member:['Workspace member','gray']};
    const [label,tone] = roles[['owner','super_founder'].includes(item.role) ? 'founder' : item.role] || ['Member','gray'];
    const photo = photoBadge(title, item.avatar_url || (item.user_id === view.user ? view.profile?.avatar_url : ''));
    const editable = view.tab !== 'Invitations' && item.user_id && item.user_id !== view.user &&
      item.user_id !== view.workspace.user_id && tone !== 'red' &&
      !(view.workspace.parent_workspace_id && view.workspace.is_global) &&
      ['owner','super_founder','founder'].includes(view.workspace.current_user_role);
    const detail = view.tab === 'Invitations' ? entry.cells[1] : item.operational_label;
    const body = photo + '<span class="grow"><strong>' + escape(title) + '</strong>' +
      '<span class="member-role ' + tone + '">' + label + '</span>' + (detail ? '<small>' + escape(detail) + '</small>' : '') + '</span>';
    return editable ? '<button class="record-row member" data-action="member:' + escape(item.user_id) + '">' +
      body + icon('ChevronRight') + '</button>' : '<div class="record-row member">' + body + '</div>';
  }

  function integrations(view) {
    const provider = (title, key, image) => {
      const connection = view[key];
      const description = connection?.error || (connection?.connected
        ? [connection.github_login || connection.team, connection.channel].filter(Boolean).join(' · ') || 'Connected'
        : key === 'github' ? 'Connect repositories and sync issues' : 'Connect a Slack channel');
      const action = connection?.confirmation ? 'slack-confirm' : connection?.connected ? (key === 'github' ? 'nav:/github' : 'slack-manage') : key + '-connect';
      return row(title, description, image, action, connection?.confirmation ? badge('Confirm') : connection?.connected ? badge('Connected') : icon('ChevronRight'));
    };
    return content(heading(view.workspace.name,'',button('Refresh connections','integration-refresh','RefreshCw','plain',true)) +
      card([provider('GitHub','github','Github'),provider('Slack','slack','MessagesSquare')]) +
      (view.github?.can_sync ? button('Sync repository','github-sync') : '') +
      '<p>Use the same Omnix account in your browser, then return here to check the connection.</p>');
  }

  function records(view, model) {
    if (view.path === '/decisions') return decisions(view, model);
    const graphic = model.icon || 'FileText';
    const action = view.path === '/history' || (view.path === '/team' &&
      !['owner','super_founder','founder'].includes(view.workspace.current_user_role)) ? '' : model.action ? button('Create', 'create', 'Plus', 'primary', true) :
      view.path === '/github' ? button('Open GitHub', 'github-open', 'ExternalLink', 'plain', true) : '';
    const header = heading(view.workspace.name, '', action);
    const switches = view.path === '/tasks' ? switcher(view,[['All','All'],['Mine','Assigned to me'],['Others','Others'],['Unassigned','Unassigned']])
      : view.path === '/initiatives' ? initiativePanel(view, model)
      : view.path === '/team' ? switcher(view,[['Members','Members'],['Invitations','Invitations']])
      : view.path === '/sources' ? switcher(view,[['All','All'],['Files','Files'],['Connections','Connections']]) : '';
    if (view.path === '/initiatives' && ['Progress','Calendar'].includes(view.tab) && model.rows.length)
      return content(header + switches + (view.filter ? button('Clear filters', 'clear-filter') : ''));
    const list = model.rows.map(item => {
      if (view.path === '/team') return teamMember(view, item);
      const index = model.statusIndex ?? 0;
      const metadata = item.cells.filter((cell, i) => i !== index && cell && cell !== '—').join(' · ');
      return row(item.title, metadata, graphic, item.route ? 'nav:' + item.route : item.action, badge(item.cells[index]));
    });
    return content(header + switches +
      tools(button(view.filter || 'Filter', 'filter', 'Filter'), button(view.sort || 'Sort', 'sort', 'SlidersHorizontal')) +
      (list.length ? card(list) : state('Search', model.empty || 'No matching records', 'Change the selected filter.',
        view.filter ? button('Clear filters', 'clear-filter') : '')));
  }

  function search(view) {
    return content(
      `<div class="row"><div class="grow search-input">${icon('Search')}<input id="search" type="search" aria-label="Search workspace" placeholder="Search workspace" value="${escape(view.query)}"></div>${button('Filter', 'filter', 'Filter', '', true)}</div><div id="search-results" aria-live="polite"></div>`);
  }

  function searchResults(view, items, pending, error) {
    if (pending || error) return base.searchResults(view, items, pending, error);
    const pictures = { 'AI chat': 'MessagesSquare', Decision: 'BookOpen', Task: 'ListTodo', Source: 'FolderOpen', Discussion: 'MessagesSquare', Initiative: 'Flag' };
    return items.length ? card(items.map(item => row(item.title, item.label, pictures[item.label] || 'FileText', 'nav:' + item.route)))
      : state('Search', view.query ? 'No results' : 'Search this workspace', view.query ? 'Try another search or clear the type filter.' : '');
  }

  function inbox(view) {
    const choice = view.tab || 'All activity';
    const filters = [['All', 'All activity'], ['Unread', 'Unread'], ['Mentions', 'Mentions']];
    const segments = `<div class="segments" role="group" aria-label="Inbox filters">${filters.map(([text, key]) => button(text, 'tab:' + key, '', '', false, `aria-pressed="${choice === key}"`)).join('')}</div>`;
    const markAll = button(view.markReadPending ? 'Marking…' : 'Mark all read', 'mark-read', 'Check', 'plain', true, view.unread && !view.markReadPending ? '' : 'disabled');
    return content(tools(markAll) +
      (view.appUpdate ? card([row(`Omnix ${view.appUpdate} is available`, 'App update', 'Download', 'app-update')]) : '') +
      card([row('Mac agent activity', 'See sessions that need input, finished, or failed', 'Terminal', 'mobile-control-inbox')]) +
      segments + (view.inbox.length ? card(view.inbox.map(item => row(item.title, item.subtitle || date(item.updated), item.action.startsWith('mention:') ? 'Bell' : 'ListTodo', item.action, item.unread ? badge('Unread') : '')))
        : state('Inbox', 'You’re caught up', 'New activity will appear here.')));
  }

  const clock = value => Date.parse(value) ? new Date(value).toLocaleTimeString([], {hour:'numeric',minute:'2-digit'}) : '';
  const channelRoute = id => '/conversations?id=' + encodeURIComponent(id);
  const topicMatches = (channel,query) => [channel.name, channel.purpose, channel.last_message_preview]
    .some(text => text?.toLowerCase().includes(query));

  function channelList(view) {
    const query = view.query.trim().toLowerCase().replace(/^#/, '');
    const visible = view.channels.filter(channel => (view.tab !== 'Unread' || channel.unread) && topicMatches(channel,query));
    const group = (title,channels) => {
      if (!channels.length) return '';
      const rows = channels.map(channel => {
        const when = channel.last_message_at;
        const recent = new Date(when).toDateString() === new Date().toDateString();
        const description = channel.last_message_preview || channel.purpose || 'No messages yet';
        const symbol = channel.channel_type === 'announcement' ? icon('Bell') : '#';
        return '<button type="button" class="plain room-link' + (channel.unread ? ' unread' : '') + '" data-action="nav:' + escape(channelRoute(channel.id)) + '">' +
          '<span class="room-symbol" aria-hidden="true">' + symbol + '</span>' +
          '<span class="room-caption"><strong>' + escape(channel.name) + '</strong><span>' + escape(description) + '</span></span>' +
          '<span class="room-meta">' + (when ? escape(recent ? clock(when) : date(when)) : '') +
          (channel.unread ? '<span class="room-dot" role="img" aria-label="Unread"></span>' : '') + '</span></button>';
      });
      return '<section><h2>' + title + '</h2>' + rows.join('') + '</section>';
    };
    return group('Announcements',visible.filter(item => item.channel_type === 'announcement')) +
      group('Text channels',visible.filter(item => item.channel_type !== 'announcement')) ||
      state('MessagesSquare',query ? 'No matching channels' : view.tab === 'Unread' ? 'All caught up' : 'No channels yet',
        query ? 'Try another name or keyword.' : view.tab === 'Unread' ? 'Choose All to see every channel.' : 'Create a channel to start a conversation.');
  }

  function chatMessages(view) {
    let previous;
    const speakers = new Map();
    const messages = view.messages.map((item, index) => {
      const when = new Date(item.created_at);
      const day = when.toDateString();
      const newDay = day !== previous?.day;
      const mine = item.author_user_id === view.user;
      const name = item.author_name || (mine && view.profile?.display_name) || 'Workspace member';
      const id = item.author_user_id || name;
      if (!speakers.has(id)) {
        let color = Array.from(id).reduce((sum, char) => sum + char.codePointAt(0), 0) % 5;
        const used = new Set(speakers.values());
        while (used.size < 5 && used.has(color)) color = (color + 1) % 5;
        speakers.set(id, color);
      }
      const tone = speakers.get(id);
      const grouped = !newDay && previous.id === id && when - previous.when < 300000 && !(view.threadRoot && index === 1);
      previous = {day,id,when};
      const divider = newDay && Number.isFinite(+when) ? '<div class="day-rule">' +
        (day === new Date().toDateString() ? 'Today' : escape(when.toLocaleDateString([], {month:'long',day:'numeric',year:'numeric'}))) + '</div>' : '';
      const header = grouped ? '' : photoBadge(name,item.author_avatar_url || (mine && view.profile?.avatar_url)) +
        '<header><strong>' + escape(name) + '</strong><time>' + escape(clock(item.created_at)) + '</time></header>';
      const count = item.thread_reply_count || 0;
      const reply = view.threadRoot ? '' : go(count ? count + (count === 1 ? ' reply' : ' replies') : 'Reply',
        channelRoute(view.channel.id) + '&thread=' + encodeURIComponent(item.id),'MessagesSquare',count ? 'plain reply-count' : 'plain reply-action',!count,
        'aria-label="' + escape(count ? 'View replies to ' + name : 'Reply to ' + name) + '"');
      const links = (item.context_links || []).map(link => '<span class="chat-file">' + icon('Paperclip') + escape(link.label || link.entity_type) + '</span>').join('');
      return divider + '<article class="chat-post tone-' + tone + (grouped ? ' grouped' : '') + '">' + header +
        '<p>' + escape(item.content) + (item.edited_at ? ' <small>(edited)</small>' : '') + '</p>' + links + reply + '</article>';
    });
    const intro = view.threadRoot ? '<h2>From # ' + escape(view.channel.name) + '</h2>' : view.hasOlder
      ? button('Load older messages','older-messages','History','plain')
      : '<div class="room-intro"><h2># ' + escape(view.channel.name) + '</h2><p>' +
        escape(view.channel.purpose || 'Start of the conversation') + '</p></div>';
    return intro + messages.join('') + (view.threadRoot && view.hasOlder ? button('More replies','older-messages','ChevronDown','plain') : '');
  }

  function discussions(view) {
    if (view.channel) {
      return '<main class="phone-chat room-chat"><div class="transcript" role="log" aria-label="Messages">' +
        chatMessages(view) + '</div>' + base.composer(view,'reply') + '</main>';
    }
    const filters = ['All','Unread'].map(label => button(label,'tab:' + label,'','plain',false,
      'aria-pressed="' + ((view.tab || 'All') === label) + '"')).join('');
    return '<main class="rooms"><div class="room-toolbar"><button type="button" class="plain" data-action="switch">' +
      escape(view.workspace.name) + icon('ChevronDown') + '</button>' + button('New channel','create','Plus','primary',true) + '</div>' +
      '<label class="room-search">' + icon('Search') + '<input type="search" id="channel-query" placeholder="Find a channel" aria-label="Search channels" value="' + escape(view.query) + '"></label>' +
      '<div class="room-tabs" role="group" aria-label="Channel filters">' + filters + '</div>' +
      '<div id="channel-list" class="phone-body">' + channelList(view) + '</div></main>';
  }

  return { ...base, profileIdentity, channelList, chatMessages, integrations, labels, shell, drawer, recentChats, decisionFeed, decisionDetail, activityData, analytics, home, newChat: home, more, records, search, searchResults, inbox, discussions };
}
