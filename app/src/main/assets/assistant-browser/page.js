// Injected by WebViewBrowserPage. Numbers the visible interactive elements (data-sw-id), reports
// them, and clicks or types for the assistant. Ids stay put while the document lives.
(function () {
  if (window.__stillwater) return;
  var next = 1;
  var SELECTOR = 'a[href], button, input, select, textarea, summary, [role=button], [role=link], [role=checkbox], [contenteditable=""], [contenteditable=true]';

  function clean(s) { return (s || '').replace(/\s+/g, ' ').trim().slice(0, 80); }

  function role(el) {
    var tag = el.tagName.toLowerCase(), type = (el.getAttribute('type') || '').toLowerCase(), aria = el.getAttribute('role');
    if (tag === 'select') return 'select';
    if (tag === 'input' && (type === 'checkbox' || type === 'radio') || aria === 'checkbox') return 'checkbox';
    if (tag === 'button' || tag === 'summary' || aria === 'button' ||
        tag === 'input' && ['button', 'submit', 'reset', 'image', 'file'].indexOf(type) >= 0) return 'button';
    if (tag === 'a' || aria === 'link') return 'link';
    return 'field';
  }

  function label(el) {
    var byId = el.getAttribute('aria-labelledby'), text = '';
    if (byId) text = byId.split(/\s+/).map(function (id) { var n = document.getElementById(id); return n ? n.innerText : ''; }).join(' ');
    var img = el.querySelector && el.querySelector('img[alt]');
    return clean(el.getAttribute('aria-label') || text || (el.labels && el.labels[0] && el.labels[0].innerText) ||
      el.getAttribute('placeholder') || el.innerText || (el.type !== 'password' && el.value) ||
      el.getAttribute('title') || (img && img.alt) || el.getAttribute('name'));
  }

  function visible(el) {
    if (el.disabled || el.type === 'hidden') return false;
    var r = el.getBoundingClientRect();
    if (r.width < 1 || r.height < 1 || r.bottom < 0 || r.right < 0 || r.top > innerHeight || r.left > innerWidth) return false;
    var s = getComputedStyle(el);
    return s.visibility !== 'hidden' && s.display !== 'none' && s.opacity !== '0';
  }

  function find(id) { return document.querySelector('[data-sw-id="' + id + '"]'); }

  function needsOwner(el) {
    var type = (el.getAttribute('type') || '').toLowerCase(), ac = (el.getAttribute('autocomplete') || '').toLowerCase();
    return type === 'password' || type === 'file' || ac.split(/\s+/).some(function (t) { return t.indexOf('cc-') === 0; });
  }

  window.__stillwater = {
    snapshot: function () {
      var elements = [];
      document.querySelectorAll(SELECTOR).forEach(function (el) {
        if (elements.length >= 300 || !visible(el)) return;
        var id = el.getAttribute('data-sw-id');
        if (!id) { id = String(next++); el.setAttribute('data-sw-id', id); }
        elements.push({
          id: Number(id), role: role(el), label: label(el),
          inputType: el.tagName === 'INPUT' ? (el.getAttribute('type') || 'text').toLowerCase() : null,
          autocomplete: el.getAttribute('autocomplete'),
        });
      });
      var frames = Array.prototype.map.call(document.querySelectorAll('iframe[src]'), function (f) { return f.src; });
      return { url: location.href, title: document.title, frames: frames, elements: elements };
    },
    click: function (id) {
      var el = find(id);
      if (!el) return 'stale';
      if (needsOwner(el)) return 'owner';
      el.scrollIntoView({ block: 'center' });
      el.click();
      return 'ok';
    },
    type: function (id, text, submit) {
      var el = find(id);
      if (!el) return 'stale';
      if (needsOwner(el)) return 'owner';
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
    },
    scroll: function (up) { window.scrollBy(0, (up ? -0.8 : 0.8) * innerHeight); return 'ok'; },
  };
})();
