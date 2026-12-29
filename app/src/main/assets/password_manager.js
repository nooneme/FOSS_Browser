(function () {
  'use strict';

  if (window.__fossPm) return;
  if (window.top !== window.self) return;

  var bridge = window.FossPmBridge;

  var lastSentKey = '';
  var lastSentAt = 0;
  var chipHost = null;
  var updateScheduled = false;
  var mutationObserver = null;

  function currentOrigin() {
    try {
      if (location.origin && location.origin !== 'null') return location.origin;
    } catch (e) {}
    return '';
  }

  function isVisible(el) {
    if (!el || !el.isConnected) return false;
    if (el.disabled || el.readOnly) return false;
    try {
      var style = window.getComputedStyle(el);
      if (!style || style.display === 'none' || style.visibility === 'hidden' || style.opacity === '0') {
        return false;
      }
      var rect = el.getBoundingClientRect();
      return rect.width > 0 && rect.height > 0;
    } catch (e) {
      return false;
    }
  }

  function passwordFields() {
    var nodes = document.querySelectorAll('input[type="password"]');
    var result = [];
    for (var i = 0; i < nodes.length; i++) {
      if (isVisible(nodes[i])) result.push(nodes[i]);
    }
    return result;
  }

  function scopeOf(pw) {
    var form = pw.form || (pw.closest ? pw.closest('form') : null);
    if (form) return form;
    var parent = pw.parentElement;
    for (var depth = 0; depth < 4 && parent; depth++) {
      if (parent.querySelector('input[type="text"], input[type="email"], input[type="tel"], input:not([type])')) {
        return parent;
      }
      parent = parent.parentElement;
    }
    return pw.parentElement || document;
  }

  function isTextLikeInput(el) {
    var type = (el.getAttribute('type') || 'text').toLowerCase();
    return type !== 'password' && type !== 'hidden' && type !== 'checkbox' &&
      type !== 'radio' && type !== 'submit' && type !== 'button' &&
      type !== 'file' && type !== 'image' && type !== 'reset';
  }

  function textInputs(scope) {
    var nodes = scope.querySelectorAll('input');
    var result = [];
    for (var i = 0; i < nodes.length; i++) {
      if (isTextLikeInput(nodes[i]) && isVisible(nodes[i])) result.push(nodes[i]);
    }
    return result;
  }

  function findUsernameField(pw) {
    var scope = scopeOf(pw);
    var inputs = textInputs(scope);
    var autoMatch = null;
    var emailMatch = null;
    var nameMatch = null;
    var preceding = null;
    for (var i = 0; i < inputs.length; i++) {
      var el = inputs[i];
      var type = (el.getAttribute('type') || 'text').toLowerCase();
      var auto = (el.getAttribute('autocomplete') || '').toLowerCase();
      var descriptor = ((el.name || '') + ' ' + (el.id || '') + ' ' +
        (el.getAttribute('aria-label') || '') + ' ' + (el.placeholder || '')).toLowerCase();

      if (auto.indexOf('username') >= 0 || auto.indexOf('email') >= 0) {
        if (!autoMatch) autoMatch = el;
      }
      if (type === 'email' && !emailMatch) emailMatch = el;
      if (/user|email|e-mail|login|account|phone|mobile/.test(descriptor) && !nameMatch) {
        nameMatch = el;
      }
      try {
        if (el.compareDocumentPosition(pw) & Node.DOCUMENT_POSITION_FOLLOWING) preceding = el;
      } catch (e) {}
    }
    return autoMatch || emailMatch || nameMatch || preceding;
  }

  function mainPasswordField() {
    var fields = passwordFields();
    if (!fields.length) return null;
    for (var i = 0; i < fields.length; i++) {
      if (findUsernameField(fields[i])) return fields[i];
    }
    return fields[0];
  }

  function setValue(el, value) {
    if (!el) return;
    try {
      var proto = el.tagName === 'TEXTAREA' ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;
      var desc = Object.getOwnPropertyDescriptor(proto, 'value');
      if (desc && desc.set) desc.set.call(el, value);
      else el.value = value;
    } catch (e) {
      try { el.value = value; } catch (e2) {}
    }
    try { el.dispatchEvent(new Event('input', { bubbles: true })); } catch (e) {}
    try { el.dispatchEvent(new Event('change', { bubbles: true })); } catch (e) {}
  }

  function fill(username, password) {
    try {
      var pw = mainPasswordField();
      if (!pw) return false;
      var userField = findUsernameField(pw);
      if (userField && typeof username === 'string' && username.length > 0) {
        setValue(userField, username);
      }
      setValue(pw, String(password == null ? '' : password));
      try { pw.focus(); } catch (e) {}
      return true;
    } catch (e) {
      return false;
    }
  }

  function notifySaveFor(pw) {
    if (!bridge || !pw || !pw.value) return;
    try {
      var origin = currentOrigin();
      if (!origin) return;
      var userField = findUsernameField(pw);
      var username = userField && userField.value ? String(userField.value).trim() : '';
      var password = String(pw.value);
      var key = origin + '\n' + username + '\n' + password;
      var now = Date.now();
      if (key === lastSentKey && now - lastSentAt < 2500) return;
      lastSentKey = key;
      lastSentAt = now;
      bridge.saveCandidate(origin, username, password, String(location.href));
    } catch (e) {}
  }

  function notifySaveFromForm(form) {
    if (!form || !form.querySelector) return;
    var pws = form.querySelectorAll('input[type="password"]');
    for (var i = 0; i < pws.length; i++) {
      if (pws[i].value) {
        notifySaveFor(pws[i]);
        return;
      }
    }
  }

  document.addEventListener('submit', function (e) {
    try {
      var target = e.target;
      var form = (target && target.tagName === 'FORM') ? target : (target && target.form) ? target.form : null;
      if (form) {
        notifySaveFromForm(form);
        return;
      }
      var active = document.activeElement;
      var pw = (active && active.type === 'password') ? active : mainPasswordField();
      if (pw) notifySaveFor(pw);
    } catch (err) {}
  }, true);

  var LOGIN_BUTTON_RE = /(log\s*in|sign\s*in|sign\s*up|anmelden|einloggen|登录|登入|登陆|提交|submit|continue|weiter|next|确认)/i;

  document.addEventListener('click', function (e) {
    try {
      var target = e.target;
      if (!target || !target.closest) return;
      var btn = target.closest('button, input[type="submit"], input[type="button"], [role="button"]');
      if (!btn) return;
      var type = (btn.getAttribute('type') || '').toLowerCase();
      var label = ((btn.innerText || btn.value || btn.getAttribute('aria-label') || '') + '').trim();
      var submitLike = type === 'submit' || LOGIN_BUTTON_RE.test(label);
      if (!submitLike) return;
      setTimeout(function () {
        try {
          var pw = mainPasswordField();
          if (pw && pw.value) notifySaveFor(pw);
        } catch (err) {}
      }, 250);
    } catch (err) {}
  }, true);

  document.addEventListener('keydown', function (e) {
    if (e.key !== 'Enter') return;
    try {
      var target = e.target;
      if (target && target.type === 'password' && target.value) {
        notifySaveFor(target);
      }
    } catch (err) {}
  }, true);

  function ensureChip() {
    if (chipHost) return;
    try {
      chipHost = document.createElement('div');
      chipHost.id = '__foss_pm_chip_host';
      chipHost.style.position = 'fixed';
      chipHost.style.right = '14px';
      chipHost.style.bottom = '14px';
      chipHost.style.zIndex = '2147483647';
      chipHost.style.display = 'none';

      var shadow = chipHost.attachShadow
        ? chipHost.attachShadow({ mode: 'closed' })
        : chipHost;

      var btn = document.createElement('button');
      btn.type = 'button';
      btn.textContent = '🔑';
      btn.setAttribute('aria-label', 'Fill saved password');
      btn.title = 'Fill saved password';
      btn.style.cssText = 'all: unset; box-sizing: border-box; cursor: pointer; display: flex; ' +
        'align-items: center; justify-content: center; width: 40px; height: 40px; ' +
        'border-radius: 20px; background: #3f4a35; color: #ffffff; font-size: 18px; ' +
        'line-height: 1; box-shadow: 0 2px 8px rgba(0,0,0,0.35); opacity: 0.92; ' +
        'user-select: none; -webkit-tap-highlight-color: transparent;';

      btn.addEventListener('click', function (ev) {
        ev.preventDefault();
        ev.stopPropagation();
        try {
          if (bridge) bridge.requestAutofill(currentOrigin());
        } catch (e) {}
      });

      shadow.appendChild(btn);
    } catch (e) {
      chipHost = null;
    }
  }

  function refreshChip() {
    updateScheduled = false;
    try {
      var hasPasswordField = passwordFields().length > 0;
      if (!hasPasswordField) {
        if (chipHost) chipHost.style.display = 'none';
        return;
      }
      if (!document.body && !document.documentElement) return;
      ensureChip();
      if (!chipHost) return;
      if (!chipHost.isConnected) {
        (document.body || document.documentElement).appendChild(chipHost);
      }
      chipHost.style.display = 'block';
    } catch (e) {}
  }

  function scheduleRefresh() {
    if (updateScheduled) return;
    updateScheduled = true;
    setTimeout(refreshChip, 150);
  }

  function start() {
    scheduleRefresh();
    try {
      if (mutationObserver || typeof MutationObserver === 'undefined') return;
      mutationObserver = new MutationObserver(function () { scheduleRefresh(); });
      mutationObserver.observe(document.documentElement || document, {
        childList: true,
        subtree: true
      });
    } catch (e) {}
  }

  document.addEventListener('focusin', scheduleRefresh, true);
  document.addEventListener('click', scheduleRefresh, true);
  window.addEventListener('pageshow', scheduleRefresh);
  window.addEventListener('load', scheduleRefresh);
  document.addEventListener('DOMContentLoaded', start, { once: true });
  if (document.readyState === 'interactive' || document.readyState === 'complete') {
    start();
  }

  window.__fossPm = {
    fill: fill,
    refresh: scheduleRefresh
  };
})();
