function nativeSettings({ doc, element, button, link, workspaceName, api }) {
  const sections = [
    ['profile', 'Personal info'], ['workspace', 'Workspace'],
    ['appearance', 'Appearance'], ['themes', 'Themes'], ['terms', 'Terms'],
  ];
  const pathFor = key => key === 'profile' ? '/settings' : '/settings?section=' + key;
  const web = (label, section = '') =>
    link(label, '/.well-known/omnix-web/settings' + section, 'on-settings-action');
  const themeKey = 'omnix.theme';
  const compactKey = 'omnix.compactMode';
  const motionKey = 'omnix.reduceMotion';
  const systemDark = matchMedia('(prefers-color-scheme: dark)');
  const systemMotion = matchMedia('(prefers-reduced-motion: reduce)');
  const values = new Map();
  let active;
  let workspaceValue;
  let organizationValue;
  let activeMain;
  let currentAccount;
  let profile;
  let request;
  let profileError = '';
  let editing = false;
  let photo;
  let busy = false;
  let workspaceScope;
  let workspaceRequest;

  function read(key) {
    if (values.has(key)) return values.get(key);
    try { return localStorage.getItem(key); } catch { return null; }
  }

  function apply() {
    const root = doc.documentElement;
    if (!root) return;
    const theme = read(themeKey);
    const dark = theme === 'dark' || (theme !== 'light' && systemDark.matches);
    root.dataset.onTheme = dark ? 'dark' : 'light';
    root.dataset.onCompact = read(compactKey) === 'true';
    root.dataset.onReduceMotion = read(motionKey) === 'true' || systemMotion.matches;
  }

  function store(key, value) {
    values.set(key, value);
    try {
      localStorage.setItem(key, value);
      window.dispatchEvent(new StorageEvent('storage', { key, newValue: value }));
    } catch { /* Apply for this window when storage is unavailable. */ }
    apply();
  }

  systemDark.addEventListener('change', apply);
  systemMotion.addEventListener('change', apply);
  if (doc.readyState === 'loading') doc.addEventListener('DOMContentLoaded', apply, { once: true });
  else apply();

  function row(label, description, control) {
    const group = element('div', 'on-setting-row');
    const copy = element('div', 'on-setting-copy');
    copy.append(element('strong', '', label));
    if (description) copy.append(element('p', '', description));
    group.append(copy, control);
    return group;
  }

  function toggle(label, description, key) {
    const input = element('input', 'on-setting-switch');
    input.type = 'checkbox';
    input.setAttribute('role', 'switch');
    input.setAttribute('aria-label', label);
    input.checked = read(key) === 'true';
    input.addEventListener('change', () => store(key, String(input.checked)));
    return row(label, description, input);
  }

  function themeChoices() {
    const group = element('fieldset', 'on-theme-options');
    group.append(element('legend', 'on-visually-hidden', 'Color theme'));
    for (const [key, label] of [['system', 'System'], ['light', 'Light'], ['dark', 'Dark']]) {
      const option = element('label', 'on-theme-option');
      option.dataset.preview = key;
      const input = element('input', 'on-theme-radio');
      input.type = 'radio';
      input.name = 'on-color-theme';
      input.value = key;
      input.checked = (read(themeKey) || 'system') === key;
      input.addEventListener('change', () => store(themeKey, key));
      const preview = element('span', 'on-theme-preview');
      preview.setAttribute('aria-hidden', 'true');
      option.append(input, preview, element('strong', '', label));
      group.append(option);
    }
    return group;
  }

  function content(key, panel) {
    if (key === 'profile') {
      renderProfile(panel);
      return;
    }
    const copy = {
      workspace: ['Your workspace', 'Review the workspace you’re currently using.'],
      appearance: ['App appearance', 'Choose how Omnix feels on this device.'],
      themes: ['Color theme', 'Choose an appearance or follow your device settings.'],
      terms: ['Terms and policies', 'Read the current Omnix terms and policies on the web.'],
    };
    panel.append(element('h2', '', copy[key][0]), element('p', 'on-setting-description', copy[key][1]));
    if (key === 'workspace') {
      workspaceValue = element('span', 'on-setting-value');
      organizationValue = element('span', 'on-setting-value');
      const rows = element('div', 'on-setting-rows');
      rows.append(row('Workspace', '', workspaceValue), row('Organization', '', organizationValue));
      panel.append(rows, web('Open workspace settings', '/workspace'));
    } else if (key === 'appearance') {
      const rows = element('div', 'on-setting-rows');
      rows.append(
        toggle('Compact chat history', 'Show more conversations with tighter spacing.', compactKey),
        toggle('Reduce motion', 'Limit transitions and animated effects.', motionKey),
      );
      panel.append(rows);
    } else if (key === 'themes') {
      panel.append(themeChoices());
    } else {
      panel.append(web('Read on the web', '/terms'));
    }
  }

  function profileNotice(message, error = false) {
    const notice = activeMain?.querySelector('.on-profile-notice');
    if (!notice) return;
    notice.textContent = message;
    notice.setAttribute('role', error ? 'alert' : 'status');
  }

  function avatarCard(value, displayName, panel) {
    const identity = element('div', 'on-profile-identity');
    const avatar = element('span', 'on-profile-avatar');
    avatar.setAttribute('aria-hidden', 'true');
    const showInitials = () => {
      const graphemes = typeof Intl.Segmenter === 'function' ? new Intl.Segmenter() : null;
      avatar.textContent = displayName.trim().split(/\s+/, 2).map(word => {
        if (!graphemes) return Array.from(word.normalize('NFC'))[0];
        const [first] = graphemes.segment(word);
        return first?.segment;
      }).join('').toUpperCase();
    };
    const uri = photo || value.avatar_url;
    if (uri && (/^https:\/\//i.test(uri) || /^data:image\/(jpeg|png|webp);base64,/i.test(uri))) {
      const image = element('img');
      image.alt = '';
      image.addEventListener('error', showInitials, { once: true });
      avatar.append(image);
      image.src = uri;
    } else {
      showInitials();
    }
    const description = element('div', 'on-profile-copy');
    description.append(element('h3', '', displayName), element('p', '', 'Your profile is visible to people in your workspaces.'));
    const upload = element('input', 'on-visually-hidden');
    upload.type = 'file';
    upload.accept = 'image/*';
    upload.hidden = true;
    const actions = element('div', 'on-profile-actions');
    const edit = button('Edit photo', () => upload.click(), 'on-settings-action');
    edit.disabled = busy;
    actions.append(edit);
    if (photo) {
      const save = button('Save photo', () => saveProfile({ avatar_url: photo }, 'Photo updated.'), 'on-settings-action');
      const cancel = button('Cancel', () => {
        photo = undefined;
        renderProfile(panel);
        panel.querySelector('.on-profile-actions button')?.focus();
      }, 'on-settings-action');
      save.disabled = cancel.disabled = busy;
      actions.append(save, cancel);
    }
    upload.addEventListener('change', async () => {
      const file = upload.files?.[0];
      if (!file) return;
      if (!file.type.startsWith('image/') || file.size > 4 * 1024 * 1024) {
        profileNotice('Choose an image under 4 MB.', true);
        upload.value = '';
        return;
      }
      const identity = currentAccount;
      const source = URL.createObjectURL(file);
      try {
        const bitmap = new Image();
        bitmap.src = source;
        await bitmap.decode();
        if (active !== 'profile' || currentAccount !== identity || api.context()?.user !== identity) return;
        const scale = Math.min(1, 512 / Math.max(bitmap.naturalWidth, bitmap.naturalHeight));
        const canvas = element('canvas');
        canvas.width = Math.max(1, Math.round(bitmap.naturalWidth * scale));
        canvas.height = Math.max(1, Math.round(bitmap.naturalHeight * scale));
        canvas.getContext('2d').drawImage(bitmap, 0, 0, canvas.width, canvas.height);
        photo = canvas.toDataURL('image/jpeg', 0.82);
        renderProfile(panel);
        panel.querySelectorAll('.on-profile-actions button')[1]?.focus();
      } catch {
        profileNotice('This image could not be opened. Choose another photo.', true);
      } finally {
        URL.revokeObjectURL(source);
      }
    });
    identity.append(avatar, description, actions, upload);
    return identity;
  }

  function renderProfile(panel) {
    panel.replaceChildren(element('h2', '', 'Your personal info'),
      element('p', 'on-setting-description', 'The details that help people recognize you across Omnix.'));
    if (!profile) {
      const state = element('p', '', profileError || 'Loading profile…');
      state.setAttribute('role', profileError ? 'alert' : 'status');
      panel.append(state);
      if (profileError) panel.append(button('Retry', loadProfile, 'on-settings-action'));
      return;
    }
    const displayName = profile.display_name || 'Omnix user';
    const rows = element('div', 'on-setting-rows');
    let nameRow;
    if (editing) {
      const editor = element('form', 'on-profile-editor');
      const name = element('input');
      name.type = 'text';
      name.value = displayName;
      name.required = true;
      name.maxLength = 80;
      name.setAttribute('aria-label', 'Display name');
      const save = element('button', 'on-settings-action', 'Save');
      save.type = 'submit';
      const cancel = button('Cancel', cancelName, 'on-settings-action');
      editor.append(name, save, cancel);
      editor.addEventListener('submit', event => {
        event.preventDefault();
        const display_name = name.value.trim();
        if (!display_name) {
          profileNotice('Enter a display name.', true);
          name.focus();
        } else {
          saveProfile({ display_name }, 'Display name updated.');
        }
      });
      editor.addEventListener('keydown', event => {
        if (event.key === 'Escape' && !busy) cancelName();
      });
      nameRow = editor;
      function cancelName() {
        editing = false;
        renderProfile(panel);
        panel.querySelector('[data-edit-name]')?.focus();
      }
    } else {
      nameRow = element('div', 'on-profile-actions');
      const edit = button('Edit name', () => {
        editing = true;
        renderProfile(panel);
        const input = panel.querySelector('[aria-label="Display name"]');
        input?.focus();
        input?.select();
      }, 'on-settings-action');
      edit.dataset.editName = '';
      nameRow.append(element('span', 'on-setting-value', displayName), edit);
    }
    const username = (profile.username || profile.handle || '').replace(/^@/, '');
    const handle = element('div', 'on-profile-actions');
    handle.append(element('span', 'on-setting-value', username ? '@' + username : 'No username reserved'));
    if (username) {
      const copy = button('Copy', async () => {
        try {
          await navigator.clipboard.writeText('@' + username);
          profileNotice('Username copied.');
        } catch {
          profileNotice('Copy is unavailable. You can select the username to copy it.', true);
        }
      }, 'on-settings-action');
      copy.setAttribute('aria-label', 'Copy username');
      handle.append(copy);
    }
    const email = profile.email?.includes('@') ? profile.email.slice(0, 1) + '••••@••••' : 'No email available';
    rows.append(row('Name', 'How you appear to your teammates', nameRow),
      row('Username', 'Reserved handle', handle), row('Email', 'Your account email', element('span', 'on-setting-value', email)));
    const notice = element('p', 'on-profile-notice');
    notice.setAttribute('role', 'status');
    panel.append(avatarCard(profile, displayName, panel), rows, notice);
  }

  async function loadProfile() {
    const panel = activeMain?.querySelector('.on-settings-panel');
    if (!panel || active !== 'profile') return;
    request?.abort();
    const pending = new AbortController();
    request = pending;
    const user = currentAccount;
    profileError = '';
    renderProfile(panel);
    try {
      const data = await api.get('/profile', { signal: pending.signal });
      if (request !== pending || api.context()?.user !== user) return;
      profile = data;
    } catch (error) {
      if (request !== pending) return;
      profileError = error.status === 401 ? 'Sign in again to see your profile.' : 'Your profile could not be loaded.';
    } finally {
      if (request === pending) {
        request = undefined;
        if (active === 'profile' && panel.isConnected) renderProfile(panel);
      }
    }
  }

  async function saveProfile(payload, confirmation) {
    if (busy || api.context()?.user !== currentAccount) return;
    const panel = activeMain.querySelector('.on-settings-panel');
    const pending = new AbortController();
    request = pending;
    const user = currentAccount;
    busy = true;
    const controls = [...panel.querySelectorAll('button, input')];
    controls.forEach(control => { control.disabled = true; });
    profileNotice('Saving…');
    try {
      const updated = await api.patch('/profile', payload, pending.signal);
      if (request !== pending || api.context()?.user !== user) return;
      profile = updated;
      if (doc.documentElement.hasAttribute('data-on-desktop')) {
        doc.dispatchEvent(new CustomEvent('omnix:desktop-profile-saved', { detail: { user, profile } }));
      }
      editing = false;
      photo = undefined;
      if (panel.isConnected && active === 'profile') {
        renderProfile(panel);
        profileNotice(confirmation);
        panel.querySelector(payload.display_name ? '[data-edit-name]' : '.on-profile-actions button')?.focus();
      }
    } catch (error) {
      if (request !== pending) return;
      controls.forEach(control => { control.disabled = false; });
      profileNotice(error.status === 401 ? 'Sign in again to update your profile.' : 'Could not save. Try again.', true);
    } finally {
      if (request === pending) {
        request = undefined;
        busy = false;
        panel.querySelectorAll(':disabled').forEach(control => { control.disabled = false; });
      }
    }
  }

  async function organizationFor(current, output) {
    const pending = new AbortController();
    workspaceRequest?.abort();
    workspaceRequest = pending;
    output.textContent = current?.workspace ? 'Loading…' : 'No workspace selected';
    if (!current?.workspace) return;
    try {
      const workspaces = await api.get('/workspaces/hierarchy', { signal: pending.signal });
      if (pending.signal.aborted || !api.sameScope(current)) return;
      function includes(nodes, id) {
        return nodes.some(node => node.id === id || includes(node.subspaces || [], id));
      }
      const root = workspaces.find(entry => includes([entry], current.workspace));
      output.textContent = root?.name || 'View on the web';
    } catch {
      if (!pending.signal.aborted) output.textContent = 'View on the web';
    }
  }

  function unmount() {
    activeMain?.removeAttribute('data-on-settings-active');
    activeMain?.querySelector('.on-settings')?.remove();
    activeMain = undefined;
    active = undefined;
    workspaceScope = undefined;
    workspaceRequest?.abort();
    request?.abort();
    request = undefined;
    busy = false;
    editing = false;
    photo = undefined;
    profile = undefined;
  }

  return function sync(main, path) {
    if (!main || !/^\/settings(?:\/|$)/.test(path)) {
      if (activeMain) unmount();
      return;
    }
    const candidate = new URLSearchParams(location.search).get('section') || path.split('/')[2];
    const key = sections.some(([id]) => id === candidate) ? candidate : 'profile';
    const user = api.context()?.user;
    if (activeMain !== main || currentAccount !== user || !main.querySelector('.on-settings')) {
      unmount();
      currentAccount = user;
      activeMain = main;
      const view = element('section', 'on-settings on-settings-host');
      view.dataset.omnixNative = '';
      const heading = element('h1', '', 'Settings');
      const intro = element('p', 'on-setting-description', doc.documentElement.hasAttribute('data-on-desktop')
        ? 'Your profile and preferences for this app.' : 'Simple controls for your account and workspace.');
      const nav = element('nav', 'on-settings-tabs');
      nav.setAttribute('aria-label', 'Settings sections');
      for (const [id, label] of sections) {
        const tab = element('a', '', label);
        tab.href = pathFor(id);
        tab.dataset.section = id;
        tab.addEventListener('click', event => {
          if (event.metaKey || event.ctrlKey || event.shiftKey || event.altKey || event.button) return;
          event.preventDefault();
          if (busy) return;
          const next = (path === '/settings/profile' || path === '/settings' ? path : '/settings') +
            (id === 'profile' ? '' : '?section=' + id);
          if (location.pathname + location.search !== next) history.pushState(null, '', next);
          sync(main, location.pathname);
        });
        nav.append(tab);
      }
      const footer = element('footer', 'on-settings-footer');
      footer.append(web('Manage other settings on the web'));
      view.append(heading, intro, nav, element('div', 'on-settings-panel'), footer);
      main.dataset.onSettingsActive = '';
      main.append(view);
    }
    const settings = main.querySelector('.on-settings');
    if (active !== key) {
      active = key;
      editing = false;
      photo = undefined;
      workspaceScope = undefined;
      workspaceRequest?.abort();
      for (const tab of settings.querySelectorAll('a[data-section]')) {
        if (tab.dataset.section === key) {
          tab.setAttribute('aria-current', 'page');
          requestAnimationFrame(() => tab.scrollIntoView({ block: 'nearest', inline: 'nearest' }));
        } else tab.removeAttribute('aria-current');
      }
      const panel = settings.querySelector('.on-settings-panel');
      panel.replaceChildren();
      content(key, panel);
      if (key === 'profile' && !profile && !request) loadProfile();
    }

    if (key === 'workspace') {
      const current = workspaceName();
      if (workspaceValue.textContent !== current) workspaceValue.textContent = current;
      const scoped = api.context();
      const identity = (scoped?.user || '') + ':' + (scoped?.workspace || '');
      if (workspaceScope !== identity) {
        workspaceScope = identity;
        organizationFor(scoped, organizationValue);
      }
    }
  };
}
