function installDesktopAuth(css, platform) {
  const doc = document;
  const phone = platform === 'ios' || platform === 'android';
  if (phone) {
    const installed = Symbol.for('omnix.workspace.auth');
    doc.documentElement.dataset.onDesktop = '';
    doc.documentElement.dataset.onPhoneAuth = '';
    if (doc[installed]) return;
    doc[installed] = true;
  }

  const element = (tag, className, label) => {
    const node = doc.createElement(tag);
    if (className) node.className = className;
    if (label) node.textContent = label;
    return node;
  };
  function button(label, action, className) {
    const node = element('button', className, label);
    node.type = 'button';
    node.addEventListener('click', action);
    return node;
  }
  function link(label, href) {
    const node = element('a', '', label);
    node.href = href;
    return node;
  }
  function syncAuth() {
    if (phone && location.pathname !== '/login') return;
    if (phone && !doc.documentElement.hasAttribute('data-on-phone-auth')) {
      doc.documentElement.dataset.onDesktop = '';
      doc.documentElement.dataset.onPhoneAuth = '';
    }
    if (phone) {
      // The hosted email-code screen and legacy forms use different card layouts.
      const form = doc.querySelector('input[type="email"]')?.form;
      const shortcut = doc.querySelector('.on-phone-omux');
      if (shortcut && (!form || shortcut.previousElementSibling !== form)) shortcut.remove();
      if (form && !doc.querySelector('.on-phone-omux')) {
        form.after(button('Open Omux', () => window.omnixOpenShortcut?.('control'), 'on-phone-omux'));
      }
    }
    const legacy = doc.querySelector('.auth-page-shell form');
    const card = doc.querySelector('[class*="Auth_formCard"]') || legacy?.parentElement;
    if (!card) return;
    if (legacy) {
      card.dataset.onLegacyAuthCard = '';
      const oldHeader = card.querySelector('.auth-hero-mark')?.parentElement;
      oldHeader?.setAttribute('data-on-legacy-auth-heading', '');
    }
    if (!card.querySelector('.on-desktop-auth-brand')) {
      const brand = element('div', 'on-desktop-auth-brand');
      brand.append(element('span', 'on-desktop-mark'), element('strong', '', 'Omnix'));
      card.prepend(brand);
    }
    if (location.pathname !== '/login') return;
    const form = card.querySelector('form');
    const google = () => [...(form?.querySelectorAll('button[type="button"]') || [])].find(node =>
      node.hasAttribute('data-on-google') || /^(Continue with )?Google$/i.test(node.textContent.trim()));
    const googleButton = google();
    if (!googleButton || !form.querySelector('input[type="email"]')) {
      card.removeAttribute('data-on-desktop-auth');
      card.querySelector('.on-desktop-auth-methods')?.remove();
      card.querySelector('.on-desktop-auth-back')?.remove();
      card.querySelector('.on-desktop-auth-copy')?.remove();
      return;
    }
    googleButton.dataset.onGoogle = '';
    let providers = googleButton;
    while (providers.parentElement !== form) providers = providers.parentElement;
    providers.dataset.onDesktopProviders = '';
    const mode = new URLSearchParams(location.search).get('desktopSignIn');
    if (!card.querySelector('.on-desktop-auth-methods')) {
      const copy = element('div', 'on-desktop-auth-copy');
      const options = element('div', 'on-auth-choose');
      const email = element('div', 'on-auth-email');
      options.append(element('h1', '', 'Sign in to Omnix'), element('p', '', phone ? 'Open your workspace from this device.' : 'Use your Omnix account to open your workspace.'));
      email.append(element('h1', '', 'Sign in with email'), element('p', '', 'Use your existing Omnix email. New here? Create an account first.'));
      copy.append(options, email);
      form.before(copy);
      const methods = element('div', 'on-desktop-auth-methods');
      methods.dataset.omnixNative = '';
      const start = link('Create an Omnix account', '/register');
      const chooseEmail = button('Sign in with email', () => {
        card.dataset.onDesktopAuth = 'email';
        form.querySelector('input[type="email"]')?.focus();
      });
      const help = link(phone ? 'Connection help' : 'Need help signing in?', '/.well-known/omnix-desktop-help');
      chooseEmail.className = 'on-desktop-primary';
      methods.append(chooseEmail, start, help);
      const back = button('Back to sign in', () => {
        card.dataset.onDesktopAuth = 'choose';
        start.focus();
      }, 'on-desktop-auth-back');
      card.dataset.onDesktopAuth = mode === 'email' ? 'email' : 'choose';
      card.append(methods, back);
      if (card.dataset.onDesktopAuth === 'email') form.querySelector('input[type="email"]')?.focus();
    }

  }

  doc.documentElement.dataset.onDesktop = '';
  const style = element('style');
  style.textContent = css;
  doc.head.append(style);
  const observe = new MutationObserver(syncAuth);
  observe.observe(doc.body, { childList: true, subtree: true, characterData: true, attributes: true, attributeFilter: ['disabled'] });
  syncAuth();
}
