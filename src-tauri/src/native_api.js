function nativeApi() {
  const isID = value => typeof value === 'string' && /^[0-9a-f-]{36}$/i.test(value);

  function storedSession() {
    try { return JSON.parse(localStorage.getItem('omnix.firebase.auth') || localStorage.getItem('omnix.supabase.auth')); }
    catch { return null; }
  }

  function context() {
    try {
      const value = storedSession();
      if (!isID(value?.user?.id) || !value.access_token || value.expires_at <= Date.now() / 1000) return null;
      const scoped = localStorage.getItem('omnix.activeWorkspaceId.' + value.user.id);
      const workspace = scoped || localStorage.getItem('omnix.activeWorkspaceId');
      const metadata = value.user.user_metadata || {};
      const profileText = field => typeof field === 'string' ? field : undefined;
      return {
        user: value.user.id,
        token: value.access_token,
        workspace: isID(workspace) ? workspace : null,
        profile: {
          display_name: profileText(metadata.full_name) || profileText(metadata.name),
          username: profileText(metadata.username),
          email: profileText(value.user.email),
          avatar_url: profileText(metadata.avatar_url) || profileText(metadata.picture) || profileText(value.user.photoURL),
        },
      };
    } catch {
      return null;
    }
  }

  function sameScope(previous) {
    const current = context();
    return !!current && current.user === previous.user && current.workspace === previous.workspace;
  }

  async function request(path, { signal, method = 'GET', body, workspace, raw = false } = {}) {
    const session = context();
    if (!session) throw Object.assign(new Error('Sign in again to continue.'), { status: 401 });
    const headers = { Authorization: 'Bearer ' + session.token, Accept: 'application/json' };
    if (workspace) headers['X-Omnix-Workspace'] = workspace;
    const multipart = body instanceof FormData;
    if (body !== undefined && !multipart) headers['Content-Type'] = 'application/json';
    if (raw) headers.Accept = '*/*';
    const response = await fetch('/api' + path, {
      headers, method, body: multipart ? body : JSON.stringify(body), redirect: 'error', signal,
    });
    if (!response.ok) throw Object.assign(new Error('Omnix could not load this view.'), { status: response.status });
    if (raw) return response;
    if (response.status !== 204) return response.json();
  }

  return {
    context,
    sessionUser: () => storedSession()?.user?.id,
    sameScope,
    get: request,
    request,
    patch: (path, body, signal) => request(path, { method: 'PATCH', body, signal }),
  };
}
