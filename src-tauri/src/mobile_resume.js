function mobileResume(storage) {
  const prefix = 'omnix.mobile.resume.v1.';
  const day = 24 * 60 * 60 * 1000;
  const key = (user, workspace = '') => `${prefix}${user}.${workspace}`;

  function read(user, workspace) {
    try {
      const value = JSON.parse(storage.getItem(key(user, workspace)));
      return value && typeof value === 'object' ? value : {};
    } catch { return {}; }
  }

  function write(user, workspace, update) {
    try {
      storage.setItem(key(user, workspace), JSON.stringify({ ...read(user, workspace), ...update }));
    } catch { /* Resume is optional when device storage is full or disabled. */ }
  }

  // A page dated in the future (for example after the device clock moved back) is not fresh.
  function fresh(entry) {
    const updated = entry?.updated;
    if (typeof updated !== 'number' || !Number.isFinite(updated)) return false;
    const age = Date.now() - updated;
    return age >= 0 && age < day;
  }

  function savePage(user, workspace, route, entry) {
    const pages = Object.entries(read(user, workspace).pages || {}).filter(([name, page]) => name !== route && fresh(page));
    if (JSON.stringify(entry).length > 240_000) return;
    write(user, workspace, { pages: Object.fromEntries([...pages.slice(-7), [route, entry]]) });
  }

  function saveDraft(user, workspace, route, text) {
    const draftScope = workspace + '.drafts';
    const drafts = Object.entries(read(user, draftScope)).filter(([name]) => name !== route);
    if (text) drafts.push([route, text]);
    try {
      storage.setItem(key(user, draftScope), JSON.stringify(Object.fromEntries(drafts.slice(-16))));
    } catch { /* The current draft stays available in memory. */ }
  }

  function clear(user) {
    try {
      for (let i = storage.length - 1; i >= 0; i--) {
        const name = storage.key(i);
        if (name?.startsWith(key(user))) storage.removeItem(name);
      }
    } catch { /* A blocked store cannot be used for resume. */ }
  }

  return { read, write, fresh, savePage, saveDraft, clear, draft: (user, workspace, route) => read(user, workspace + '.drafts')[route] };
}
