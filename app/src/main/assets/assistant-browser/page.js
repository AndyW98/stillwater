// Evaluated by WebViewBrowserPage as `<this file>(op, id, text, submit, host, documentKey)` on every call: the helpers
// live in a fresh closure each time, so nothing the page defines on `window` stands in for them.
// Numbers the visible interactive elements (data-sw-id), reports them, and clicks or types.
// What it reports is page-supplied data: the URL and title come from the WebView, not from here.
(function (op, id, text, submit, host, documentKey) {
  var SELECTOR = 'a[href], button, input, select, textarea, summary, [role=button], [role=link], [role=checkbox], [contenteditable=""], [contenteditable=true]';

  function clean(s) { return (s || '').replace(/\s+/g, ' ').trim().slice(0, 80); }
  function attr(el, name) { return (el.getAttribute(name) || '').toLowerCase(); }

  function needsOwner(el) {
    var type = attr(el, 'type');
    return el.tagName === 'INPUT' && (type === 'password' || type === 'file') ||
      attr(el, 'autocomplete').split(/\s+/).some(function (t) { return t.indexOf('cc-') === 0; });
  }

  function role(el) {
    var tag = el.tagName.toLowerCase(), type = attr(el, 'type'), aria = el.getAttribute('role');
    if (tag === 'select') return 'select';
    if (tag === 'input' && (type === 'checkbox' || type === 'radio') || aria === 'checkbox') return 'checkbox';
    if (tag === 'button' || tag === 'summary' || aria === 'button' ||
        tag === 'input' && ['button', 'submit', 'reset', 'image', 'file'].indexOf(type) >= 0) return 'button';
    if (tag === 'a' || aria === 'link') return 'link';
    return 'field';
  }

  // Never what's typed into a field: only a button input's value is its caption.
  function label(el) {
    var byId = el.getAttribute('aria-labelledby'), named = '';
    if (byId) named = byId.split(/\s+/).map(function (i) { var n = document.getElementById(i); return n ? n.innerText : ''; }).join(' ');
    var isField = el.tagName === 'INPUT' || el.tagName === 'TEXTAREA' || el.tagName === 'SELECT' || el.isContentEditable;
    var caption = el.tagName === 'INPUT' && ['submit', 'button', 'reset'].indexOf(attr(el, 'type')) >= 0 && !needsOwner(el) ? el.value : '';
    var img = el.querySelector && el.querySelector('img[alt]');
    return clean(el.getAttribute('aria-label') || named || (el.labels && el.labels[0] && el.labels[0].innerText) ||
      el.getAttribute('placeholder') || (!isField && el.innerText) || caption ||
      el.getAttribute('title') || (img && img.alt) || el.getAttribute('name'));
  }

  function visible(el) {
    if (el.disabled || attr(el, 'type') === 'hidden') return false;
    var r = el.getBoundingClientRect();
    if (r.width < 1 || r.height < 1 || r.bottom < 0 || r.right < 0 || r.top > innerHeight || r.left > innerWidth) return false;
    var s = getComputedStyle(el);
    return s.visibility !== 'hidden' && s.display !== 'none' && s.opacity !== '0';
  }

  // An id this script could have given; anything else (planted by the page) is replaced.
  var LIMIT = 1000000;
  function ownId(el) {
    var n = Number(el.getAttribute('data-sw-id'));
    return Number.isSafeInteger(n) && n > 0 && n <= LIMIT ? n : 0;
  }

  function frames() {
    return Array.prototype.map.call(document.querySelectorAll('iframe[src]'), function (frame) { return frame.src; });
  }

  function robotCheck() {
    return /^just a moment/i.test(document.title.trim()) || frames().some(function (src) {
      try {
        var url = new URL(src), name = url.hostname.toLowerCase().replace(/\.+$/, '');
        return /(^|\.)hcaptcha\.com$/.test(name) || /(^|\.)challenges\.cloudflare\.com$/.test(name) ||
          /(^|\.)(google\.com|recaptcha\.net)$/.test(name) && url.pathname.indexOf('/recaptcha/') >= 0;
      } catch (_) { return false; }
    });
  }

  function snapshot() {
    var all = document.querySelectorAll(SELECTOR), next = 1, seen = {}, used = {}, elements = [];
    all.forEach(function (el) { var n = ownId(el); if (n) used[n] = true; if (n >= next) next = n + 1; });
    all.forEach(function (el) {
      if (elements.length >= 300 || !visible(el)) return;
      var n = ownId(el);
      if (!n || seen[n]) {
        // New ids count up; past the limit (a planted high id) they fill the lowest free number instead.
        if (next > LIMIT) next = 1;
        while (used[next]) next++;
        n = next++;
        el.setAttribute('data-sw-id', String(n));
      }
      used[n] = true;
      seen[n] = true;
      elements.push({
        id: n, role: role(el), label: label(el),
        inputType: el.tagName === 'INPUT' ? (attr(el, 'type') || 'text') : null,
        autocomplete: el.getAttribute('autocomplete'),
      });
    });
    return { frames: frames(), elements: elements };
  }

  function target() {
    var found = document.querySelectorAll('[data-sw-id="' + Number(id) + '"]');
    if (found.length !== 1) return 'stale';  // gone, or the page copied the id onto another element
    var el = found[0];
    if (needsOwner(el)) return 'owner';
    return el;
  }

  function click() {
    var el = target();
    if (typeof el === 'string') return el;
    el.scrollIntoView({ block: 'center' });
    el.click();
    return 'ok';
  }

  function type() {
    var el = target();
    if (typeof el === 'string') return el;
    if (role(el) !== 'field' && role(el) !== 'select') return 'stale';
    el.focus();
    if (el.isContentEditable) {
      el.textContent = text;
    } else {
      var proto = el.tagName === 'TEXTAREA' ? HTMLTextAreaElement.prototype : el.tagName === 'SELECT' ? HTMLSelectElement.prototype : HTMLInputElement.prototype;
      // The native setter, so frameworks that track the value (React) see the change.
      Object.getOwnPropertyDescriptor(proto, 'value').set.call(el, text);
    }
    el.dispatchEvent(new Event('input', { bubbles: true }));
    el.dispatchEvent(new Event('change', { bubbles: true }));
    if (submit) {
      var enter = { key: 'Enter', code: 'Enter', keyCode: 13, which: 13, bubbles: true, cancelable: true };
      var go = el.dispatchEvent(new KeyboardEvent('keydown', enter));
      el.dispatchEvent(new KeyboardEvent('keyup', enter));
      if (go && el.form) { if (el.form.requestSubmit) el.form.requestSubmit(); else el.form.submit(); }
    }
    return 'ok';
  }

  var root = document.documentElement;
  var actualHost = location.hostname.toLowerCase().replace(/^\[|\]$/g, '').replace(/\.+$/, '');
  if (!root || !host || actualHost !== host) return 'stale';
  if (op === 'signals') return { frames: frames() };
  if (op === 'snapshot') {
    root.setAttribute('data-sw-document', documentKey);
    return robotCheck() ? { frames: frames() } : snapshot();
  }
  if (root.getAttribute('data-sw-document') !== documentKey) return 'stale';
  if (robotCheck()) return 'robot';
  if (op === 'verify') return 'ok';
  if (op === 'click') return click();
  if (op === 'type') return type();
  if (op === 'scroll') { window.scrollBy(0, (id < 0 ? -0.8 : 0.8) * innerHeight); return 'ok'; }
  return 'unknown';
})
