(() => {
  // The native app reads only the first-party workspace and borrows the current
  // access token. The workspace remains the sole owner of token refresh.
  if (location.origin !== 'https://www.omni-x.co.in' || window !== top) return null;
  const context = { theme: 'light' };
  function readSession(key) {
    try { return JSON.parse(localStorage.getItem(key)); }
    catch { return null; }
  }
  function validSession(session) {
    return typeof session?.access_token === 'string' && session.access_token.length > 0 &&
      session.access_token.length <= 8192 && Number.isFinite(session.expires_at) &&
      session.expires_at > Date.now() / 1000 && /^[0-9a-f-]{36}$/i.test(session.user?.id ?? '');
  }
  try {
    const shellTheme = document.getElementById('omnix-desktop')?.dataset.theme;
    const preference = localStorage.getItem('omnix.desktop.theme') ?? localStorage.getItem('omnix.theme');
    context.theme = ['dark', 'light'].includes(shellTheme) ? shellTheme :
      preference === 'dark' || (preference === 'system' && matchMedia('(prefers-color-scheme: dark)').matches) ?
        'dark' : 'light';

    context.reduce_motion = localStorage.getItem('omnix.reduceMotion') === 'true' ||
      matchMedia('(prefers-reduced-motion: reduce)').matches;

    const workspace = readSession('omnix.firebase.auth');
    const supabase = readSession('omnix.supabase.auth');
    const active = validSession(workspace) ? workspace : supabase;
    if (!validSession(active)) return context;
    const { user } = active;
    const directory = validSession(supabase) && supabase.user.id.toLowerCase() === user.id.toLowerCase() ?
      supabase : null;
    const profile = window.omnixControlProfile?.(user.id);
    const name = profile?.name || user.user_metadata?.full_name || user.user_metadata?.name;
    const photo = profile?.photo;
    return {
      ...context,
      user_id: user.id,
      access_token: directory?.access_token ?? '',
      expires_at: directory?.expires_at ?? 0,
      ...(typeof includeOmuxWorkspaceSession === 'boolean' && includeOmuxWorkspaceSession ? {
        workspace_access_token: active.access_token,
        workspace_expires_at: active.expires_at,
      } : {}),
      name: typeof name === 'string' ? name.trim().slice(0, 100) : '',
      photo: typeof photo === 'string' && photo.length <= 1_000_000 &&
        /^(https:\/\/|data:image\/(?:png|jpeg|webp);base64,)/i.test(photo) ? photo : '',
    };
  } catch {
    return context;
  }
})()
