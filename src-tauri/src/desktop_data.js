function desktopData(api, view) {
  const taskStatus = { ToDo: 'idea', 'To do': 'planned', 'In progress': 'active', Blocked: 'review', Done: 'complete' };
  const decisionStatus = { Proposed: 'proposed', Approved: 'accepted', Rejected: 'rejected', Archived: 'superseded' };
  const initiativeStatus = { Draft: 'draft', 'In progress': 'active', 'On track': 'focused', 'At risk': 'at_risk', Done: 'complete' };
  const display = values => Object.fromEntries(Object.entries(values).map(([label, value]) => [value, label]));
  const taskLabels = { ...display(taskStatus), idea: 'To do' };
  const decisionLabels = display(decisionStatus);
  const initiativeLabels = display(initiativeStatus);
  const cap = text => text ? text.charAt(0).toUpperCase() + text.slice(1).replaceAll('_', ' ') : '—';
  const array = value => Array.isArray(value) ? value : [];
  const first = (item, ...keys) => keys.map(key => item[key]).find(Boolean);
  const route = (path, id, query = 'id') => `${path}?${query}=${encodeURIComponent(id)}`;
  const scoped = (workspace, resource) => `/workspaces/${encodeURIComponent(workspace)}/${resource}`;
  const integration = (workspace, resource) => `/integrations/github/${resource}?workspace_id=${encodeURIComponent(workspace)}`;
  const fileStatus = item => ({ completed: 'Indexed', complete: 'Indexed', processed: 'Indexed', ready: 'Indexed', failed: 'Index failed', processing: 'Indexing', pending: 'Queued' })[item.processing_status || item.status] || cap(item.processing_status || item.status);
  const flags = {
    '/decisions': { resource: 'decisions', action: 'New decision', hint: 'Find what was decided, who owns it, and what happened next.', columns: ['Decision', 'Status', 'Owner', 'Updated'], tabs: ['All decisions', 'Proposed', 'Approved'], statusChoices: decisionStatus, icon: 'BookOpen' },
    '/tasks': { resource: 'tasks', action: 'New task', hint: 'Track owners, priorities, and next steps.', columns: ['Task', 'Status', 'Assignee', 'Priority', 'Due'], tabs: ['All tasks', 'Assigned to me', 'Completed'], statusChoices: { 'To do': 'planned', 'In progress': 'active', Blocked: 'review', Done: 'complete' }, icon: 'ListTodo' },
    '/initiatives': { resource: 'initiatives', action: 'New initiative', hint: 'Track work that spans tasks, decisions, and people.', columns: ['Initiative', 'Status', 'Owner', 'Updated'], tabs: ['All initiatives', 'Active', 'Completed'], statusChoices: initiativeStatus, icon: 'Flag' },
    '/history': { action: 'New chat', hint: 'Find and resume previous AI chats.', columns: ['Conversation', 'Status', 'Workspace', 'Updated'], tabs: ['All conversations', 'Archived'], icon: 'History' },
    '/sources': { action: 'Add source', hint: 'Manage files and repositories Omnix can use as context.', columns: ['Source', 'Type', 'Status', 'Updated'], tabs: ['All sources', 'Files', 'GitHub'], empty: 'No sources yet', statusIndex: 1, icon: 'FolderOpen' },
    '/team': { action: 'Invite member', hint: 'Manage workspace members, roles, and invitations.', columns: ['Member', 'Role', 'Status', 'Last active'], tabs: ['Members', 'Invitations'], statusIndex: 1, icon: 'Users' },
    '/github': { columns: ['Title', 'State', 'Author', 'Updated'], tabs: ['Pull requests', 'Issues'], icon: 'Github' },
  };

  function makeRow(path, item, state, ordinal) {
    const updated = view.date(first(item, 'updated_at', 'created_at'));
    const owner = path === '/decisions' ? first(item,'owner_name','creator_name','owner_email') || 'Unassigned' : item.owner_user_id && item.owner_user_id === state.user ? 'You' : first(item, 'owner_name', 'owner_email')
      || (item.owner_user_id ? 'Workspace member' : 'Unassigned');
    if (path === '/decisions') return { title: item.title, cells: [decisionLabels[item.status] || cap(item.status), owner, updated], route: route(path, item.id) };
    if (path === '/tasks') return { title: item.title, cells: [taskLabels[item.status] || cap(item.status), owner, item.priority ? cap(item.priority) : '—', view.date(item.due_date)], route: route(path, item.id) };
    if (path === '/initiatives') return { title: item.title, cells: [initiativeLabels[item.status] || cap(item.status), owner, updated], route: route(path, item.id) };
    if (path === '/history') return { title: item.title || 'Untitled conversation', cells: [item.is_archived ? 'Archived' : 'Active', state.workspace.name, updated], route: route('/chat', item.id, 'conversation') };
    if (path === '/sources' && item.connector_type) return { title: item.display_name, cells: [cap(item.connector_type), cap(item.status), updated], action: 'connector:' + item.id };
    if (path === '/sources') return item.repository ? { title: item.repository, cells: ['GitHub', 'Connected', updated], route: '/github' } : { title: item.file_name || 'Untitled file', cells: ['File', fileStatus(item), updated], action: 'download:' + item.id };
    if (path === '/team') return { title: first(item, 'full_name', 'email', 'handle') || (ordinal ? `Workspace member ${ordinal}${item.role ? ', ' + cap(item.role) : ''}` : 'Workspace member'), cells: [cap(item.role), item.status === 'pending' ? 'Invited' : item.status ? cap(item.status) : 'Active', updated] };
    return { title: `${(item.issue_number || item.number) ? '#' + (item.issue_number || item.number) + '  ' : ''}${item.title || 'Issue'}`, cells: [cap(item.state), item.author_login ? '@' + item.author_login : '—', updated], action: 'external:' + (item.html_url || item.url || '') };
  }

  function records(path, items, state) {
    const model = flags[path];
    const github = path === '/github' && !state.phone;
    const issues = state.tab === 'Issues' || (github && !state.tab && !state.github?.inherited);
    if (github) {
      const query = (state.githubQuery || '').trim().toLowerCase();
      // Filter raw records before formatting dates and building table rows.
      items = items.filter(item => {
        if (Boolean(item.issue_number) !== issues) return false;
        if (state.filter && cap(item.state) !== state.filter) return false;
        return !query || `#${item.issue_number || item.number} ${item.title} @${item.author_login || ''}`.toLowerCase().includes(query);
      });
    }
    // Number unnamed members within this list so each row gets a distinct name.
    let unnamedMembers = 0;
    let rows = items.map(item => {
      const unnamed = path === '/team' && !item.status && !first(item, 'full_name', 'email', 'handle');
      return { item, ...makeRow(path, item, state, unnamed ? ++unnamedMembers : undefined) };
    }).filter(({ item, cells }) => {
      if (state.filter && !cells.includes(state.filter)) return false;
      if (path === '/tasks' && state.tab === 'Assigned to me') return item.owner_user_id === state.user;
      if (path === '/tasks' && state.tab === 'Others') return !!item.owner_user_id && item.owner_user_id !== state.user;
      if (path === '/tasks' && state.tab === 'Unassigned') return !item.owner_user_id;
      if (path === '/tasks' && state.tab === 'Completed') return item.status === 'complete';
      if (path === '/decisions' && ['Proposed', 'Approved'].includes(state.tab)) return cells[0] === state.tab;
      if (path === '/initiatives' && state.tab === 'Completed') return item.status === 'complete';
      if (path === '/initiatives' && state.tab === 'Active') return item.status !== 'complete';
      if (path === '/history') return !!item.is_archived === (state.tab === 'Archived');
      if (path === '/sources' && state.tab === 'Files') return !item.repository && !item.connector_type;
      if (path === '/sources' && state.tab === 'Connections') return !!(item.repository || item.connector_type);
      if (path === '/sources' && state.tab === 'GitHub') return !!item.repository;
      if (path === '/team') return !!item.status === (state.tab === 'Invitations');
      if (path === '/github' && state.phone) return Boolean(item.issue_number) === issues;
      return true;
    });
    const byName = (a, b) => a.title.localeCompare(b.title);
    const byStatus = (a, b) => a.cells[model.statusIndex ?? 0].localeCompare(b.cells[model.statusIndex ?? 0]);
    const byNewest = (a, b) => (b.item.updated_at || b.item.created_at || '').localeCompare(a.item.updated_at || a.item.created_at || '');
    const byId = (a, b) => String(a.item.id ?? '').localeCompare(String(b.item.id ?? ''));
    // Chain the remaining keys so records that tie on the primary sort key
    // still land in one deterministic order instead of input order.
    const stable = primary => (a, b) => primary(a, b) || byName(a, b) || byNewest(a, b) || byId(a, b);
    if (state.sort === 'Name A–Z') rows.sort(stable(byName));
    if (state.sort === 'Status') rows.sort(stable(byStatus));
    if (state.sort === 'Newest first') rows.sort(stable(byNewest));
    if (path === '/github') {
      const repo = state.github?.repository_full_name;
      const synced = state.github?.repository_synced_at;
      const hint = repo ? [repo, state.github.inherited && 'Shared by the super workspace',
        synced && 'Synced ' + view.date(synced), issues ? (github && 'Up to 300 synced issues') : 'Latest 100 PRs'].filter(Boolean).join(' · ') : 'Choose a repository in Integrations.';
      const total = rows.length;
      const size = 20;
      const pages = Math.max(1, Math.ceil(total / size));
      const page = Math.min(state.githubPage || 1, pages);
      if (github) rows = rows.slice((page - 1) * size, page * size);
      return { ...model, rows, hint, total, page, pages,
        tabs: state.github?.inherited ? ['Pull requests'] : github ? ['Issues', 'Pull requests'] : model.tabs,
        empty: !repo ? 'No repository connected' : state.filter || state.githubQuery ? 'No matching records' :
          issues ? 'No synced issues' : 'No pull requests' };
    }
    return { ...model, rows };
  }

  function detail(path, item) {
    const status = (path === '/tasks' ? taskLabels : path === '/decisions' ? decisionLabels : initiativeLabels)[item.status] || cap(item.status);
    const owner = first(item, 'owner_name', 'creator_name', 'owner_email') || 'Unassigned';
    const update = view.date(first(item, 'updated_at', 'created_at'));
    const related = [];
    for (const [key, href, icon] of [['linked_tasks', '/tasks', 'ListTodo'], ['linked_decisions', '/decisions', 'BookOpen'], ['linked_channels', '/conversations', 'MessagesSquare']]) {
      related.push(...array(item[key]).map(entry => ({ title: entry.title || entry.name || 'Linked record', route: route(href, entry.id || entry.channel_id), icon })));
    }
    const sections = path === '/tasks' ? [['Description', item.description], ['Activity', item.blockers?.join('\n')]] : path === '/decisions' ? [['Decision', item.description], ['Rationale', item.decision_reason]] : [['Overview', item.description], ['Linked work', item.initiative_context]];
    const properties = [['Owner', owner], ['Workspace', item.workspace_name], ['Updated', update]];
    if (path === '/tasks') properties.splice(1, 0, ['Priority', item.priority ? cap(item.priority) : '—'], ['Due date', view.date(item.due_date)]);
    if (path === '/initiatives') properties.push(['Target date', view.date(item.target_date)]);
    return { title: item.title, status, type: { '/decisions': 'Decision', '/tasks': 'Task', '/initiatives': 'Initiative' }[path], sections, properties, related, statusChoices: flags[path].statusChoices, edit: path !== '/decisions' };
  }

  async function search(workspace, query, signal, cursor = 0) {
    const params = new URLSearchParams({ q: query, limit: '50', cursor: String(cursor) });
    const result = await api.get(scoped(workspace, 'search') + '?' + params, { signal, workspace });
    const items = result.items ?? Object.values(result).flatMap(array);
    const names = { conversation: 'Discussion', channel: 'Discussion', decision: 'Decision', task: 'Task', document: 'Source', file: 'Source', source: 'Source', initiative: 'Initiative', chat: 'AI chat' };
    const rows = items.flatMap(item => {
      const link = view.safeURL(item.url);
      if (!item.title || !link || new URL(link).origin !== location.origin) return [];
      const url = new URL(link);
      return [{ ...item, route: url.pathname + url.search, label: url.pathname === '/chat' ? 'AI chat' : names[item.type] || cap(item.type) }];
    });
    const next = result.pagination?.next_cursor;
    return { items: rows, nextCursor: Number.isInteger(next) && next > cursor ? next : null };
  }

  function list(path, workspace, signal, mobile = false) {
    const get = url => api.get(url, { workspace, signal });
    const query = '?workspace_id=' + encodeURIComponent(workspace);
    if (flags[path]?.resource) return get(scoped(workspace, flags[path].resource)).then(array);
    if (path === '/history') return get('/conversations').then(items => array(items).filter(item => item.workspace_id === workspace));
    if (path === '/sources') return Promise.all([get('/files' + query + '&limit=100'), get(integration(workspace, 'connection')).catch(() => null),
      mobile ? get('/connectors' + query).catch(error => {
        if (error.status === 401) throw error;
        return [{connector_type:'connections', display_name:'Reload connections', status:'unavailable', id:'retry'}];
      }) : []]).then(([files, connection, connectors]) => [...array(files), ...array(connectors), ...(connection?.repository_full_name ? [{ repository: connection.repository_full_name, updated_at: connection.repository_synced_at }] : [])]);
    if (path === '/team') return Promise.all([get(scoped(workspace, 'members')), get(scoped(workspace, 'invites')).catch(error => { if (error.status !== 403) throw error; return []; })]).then(([members, invites]) => [...array(members), ...array(invites)]);
    return Promise.resolve([]);
  }

  function activityTarget(type) {
    if (type.includes('decision')) return '/decisions';
    if (type.includes('task')) return '/tasks';
    if (type.includes('initiative')) return '/initiatives';
    if (type.includes('channel') || type.includes('message')) return '/conversations';
    if (type.includes('source')) return '/sources';
    if (type.includes('member')) return '/team';
    return '/workspace';
  }

  function createMarkRead(send) {
    let inflight = null;
    return {
      get pending() { return inflight !== null; },
      run() {
        if (inflight) return inflight;
        let result;
        try {
          result = Promise.resolve(send());
        } catch (error) {
          return Promise.reject(error);
        }
        const promise = result.finally(() => {
          if (inflight === promise) inflight = null;
        });
        inflight = promise;
        return promise;
      },
    };
  }

  return { flags, taskStatus, decisionStatus, initiativeStatus, scoped, integration, route, array, viewRow: makeRow, records, detail, search, list, activityTarget, createMarkRead };
}
