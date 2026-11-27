/* TrackPulse themes: light / dark / ocean, plus auto (OS preference).
 *
 * Priority: per-browser choice (localStorage `tp_theme`) > server default
 * (Settings → Appearance, served by /api/settings/public) > auto > light.
 * Applies `data-theme` on <html>, injects the variable + surface stylesheet,
 * notifies pages via `window` event `tp:theme`, and supplies Google Maps
 * dark styling via `TPTheme.mapStyle()`.
 *
 * Include AFTER any page styles and BEFORE page scripts that create maps:
 *   <script src="/theme.js"></script>
 */
(function () {
  'use strict';

  var STORE_KEY = 'tp_theme';
  var VALID = ['light', 'dark', 'ocean', 'auto'];
  var serverDefault = 'auto';
  var current = 'light';
  var listeners = [];

  // ---------------------------------------------------------------------------
  // Palette: every variable used by the pages' `:root` blocks.
  // ---------------------------------------------------------------------------
  var BASE_VARS = {
    '--bg': '#f1f5f9',
    '--panel': '#ffffff',
    '--border': '#e2e8f0',
    '--text': '#0f172a',
    '--muted': '#64748b',
    '--accent': '#2563eb',
    '--online': '#10b981',
    '--alert': '#ef4444',
    '--amber': '#f59e0b',
  };

  var THEME_VARS = {
    light: {},
    dark: {
      '--bg': '#0b1220',
      '--panel': '#111c31',
      '--border': '#1e293b',
      '--text': '#e2e8f0',
      '--muted': '#94a3b8',
      '--accent': '#60a5fa',
      '--online': '#34d399',
      '--alert': '#f87171',
      '--amber': '#fbbf24',
    },
    ocean: {
      '--bg': '#062033',
      '--panel': '#0a2e47',
      '--border': '#14425f',
      '--text': '#e6f4ff',
      '--muted': '#8fb8d4',
      '--accent': '#38bdf8',
      '--online': '#2dd4bf',
      '--alert': '#fb7185',
      '--amber': '#fbbf24',
    },
  };

  // Google Maps dark styling, applied by map pages via TPTheme.mapStyle().
  var DARK_MAP_STYLE = [
    { elementType: 'geometry', stylers: [{ color: '#1b2a3a' }] },
    { elementType: 'labels.text.stroke', stylers: [{ color: '#0b1220' }] },
    { elementType: 'labels.text.fill', stylers: [{ color: '#8fa3bf' }] },
    { featureType: 'water', elementType: 'geometry', stylers: [{ color: '#0a1a2a' }] },
    { featureType: 'water', elementType: 'labels.text.fill', stylers: [{ color: '#3d5a73' }] },
    { featureType: 'road', elementType: 'geometry', stylers: [{ color: '#2a3c52' }] },
    { featureType: 'road', elementType: 'geometry.stroke', stylers: [{ color: '#1b2a3a' }] },
    { featureType: 'road', elementType: 'labels.text.fill', stylers: [{ color: '#8fa3bf' }] },
    { featureType: 'road.highway', elementType: 'geometry', stylers: [{ color: '#3b5370' }] },
    { featureType: 'poi', elementType: 'geometry', stylers: [{ color: '#16283a' }] },
    { featureType: 'poi', elementType: 'labels.text.fill', stylers: [{ color: '#5b7a94' }] },
    { featureType: 'transit', elementType: 'geometry', stylers: [{ color: '#16283a' }] },
    { featureType: 'administrative', elementType: 'geometry.stroke', stylers: [{ color: '#2a3c52' }] },
  ];

  function varsCss(selector, vars) {
    var out = selector + ' {';
    for (var k in vars) out += k + ':' + vars[k] + ';';
    return out + '}';
  }

  function buildCss() {
    var css = varsCss(':root', BASE_VARS);
    css += varsCss(':root[data-theme="dark"]', THEME_VARS.dark);
    css += varsCss(':root[data-theme="ocean"]', THEME_VARS.ocean);
    // Map canvases: dark backdrop behind the tiles so a map-style reload
    // cross-fades instead of flashing white. Light keeps the default.
    css += ':root[data-theme="dark"] #map,:root[data-theme="dark"] #heatmap-map{background:#0b1220}';
    css += ':root[data-theme="ocean"] #map,:root[data-theme="ocean"] #heatmap-map{background:#062033}';
    css += surfacesCss('dark', {
      panel2: '#0b1220',
      inputBg: '#0b1220',
      hoverBg: '#1e293b',
      accentSoft: 'rgba(96,165,250,.14)',
      infoSoft: 'rgba(96,165,250,.14)',
      infoBorder: '#1e3a8a',
      infoText: '#bfdbfe',
      amberSoft: 'rgba(251,191,36,.14)',
      dangerSoft: 'rgba(248,113,113,.14)',
      toastBg: '#e2e8f0',
      toastText: '#0f172a',
    });
    css += surfacesCss('ocean', {
      panel2: '#062033',
      inputBg: '#062033',
      hoverBg: '#14425f',
      accentSoft: 'rgba(56,189,248,.16)',
      infoSoft: 'rgba(56,189,248,.16)',
      infoBorder: '#0c4a6e',
      infoText: '#bae6fd',
      amberSoft: 'rgba(251,191,36,.16)',
      dangerSoft: 'rgba(251,113,133,.16)',
      toastBg: '#e6f4ff',
      toastText: '#062033',
    });
    css += surfacesCss('light', {
      panel2: '#f8fafc',
      inputBg: '#ffffff',
      hoverBg: '#f1f5f9',
      accentSoft: '#eff6ff',
      infoSoft: '#eff6ff',
      infoBorder: '#bfdbfe',
      infoText: '#1e40af',
      amberSoft: '#fffbeb',
      dangerSoft: '#fef2f2',
      toastBg: '#0f172a',
      toastText: '#ffffff',
    });
    // Smooth theme switching + lively online dots (elements opt in with
    // class="tp-online-dot").
    // Smooth cross-fade on every themed surface (colors only — never
    // transforms, so map markers and animations are untouched).
    css += 'html[data-theme] body,html[data-theme] body div,html[data-theme] body section,html[data-theme] body header,html[data-theme] body aside,html[data-theme] body main,html[data-theme] body table,html[data-theme] body thead,html[data-theme] body tbody,html[data-theme] body tr,html[data-theme] body th,html[data-theme] body td,html[data-theme] body input,html[data-theme] body select,html[data-theme] body button,html[data-theme] body a{transition:background-color .3s ease,color .3s ease,border-color .3s ease}';
    css += '@keyframes tp-pulse{0%{box-shadow:0 0 0 0 rgba(16,185,129,.55)}70%{box-shadow:0 0 0 9px rgba(16,185,129,0)}100%{box-shadow:0 0 0 0 rgba(16,185,129,0)}}';
    css += '.tp-online-dot{animation:tp-pulse 2.2s ease-out infinite}';
    css += '@media (prefers-reduced-motion: reduce){.tp-online-dot{animation:none}html[data-theme] body{transition:none}}';
    return css;
  }

  // Surface overrides shared by every page (class names collected across
  // all dashboard pages). Auth pages (login/setup) are already dark and
  // keep their gradient background.
  function surfacesCss(theme, p) {
    var t = ':root[data-theme="' + theme + '"]';
    var css = '';
    // Page background + base text (app pages; login/setup keep gradients).
    if (theme !== 'light') {
      css += 'html[data-theme="' + theme + '"] body{background:var(--bg);color:var(--text)}';
    }
    // Cards, panels, sidebars, modals, menus, table wrappers.
    css += t + ' .card,' + t + ' .panel,' + t + ' .stat,' + t + ' .table-wrap,' +
      t + ' .filters,' + t + ' .load-panel,' + t + ' .playback,' + t + ' #sidebar,' +
      t + ' #sidebar header,' + t + ' .controls,' + t + ' .modal,' + t + ' .tp-user-menu,' +
      t + ' .tp-modal,' + t + ' table{background:var(--panel);border-color:var(--border);color:var(--text)}';
    // Secondary headers / hover surfaces / table heads.
    css += t + ' .card-head,' + t + ' .panel-head,' + t + ' .tabs,' + t + ' thead th,' +
      t + ' .field .unit,' + t + ' .controls{background:' + p.panel2 + ';border-color:var(--border);color:var(--text)}';
    css += t + ' thead th{color:var(--muted)}';
    css += t + ' tbody td{border-color:var(--border)}';
    css += t + ' tbody tr:hover,' + t + ' .dev-card:hover,' + t + ' tr:hover{background:' + p.hoverBg + '}';
    // Text inputs.
    css += t + ' .field input,' + t + ' .field select,' + t + ' .role-select,' +
      t + ' .search-wrap input,' + t + ' .controls input,' + t + ' .controls select,' +
      t + ' .speed-select select,' + t + ' .tp-field input{background:' + p.inputBg + ';border-color:var(--border);color:var(--text)}';
    css += t + ' .search-wrap input:focus{background:' + p.inputBg + '}';
    // Secondary buttons, chips, pills.
    css += t + ' .btn.secondary,' + t + ' .step-btn,' + t + ' .follow-btn,' +
      t + ' .load-panel .panel-head button,' + t + ' .tab,' + t + ' .tab .count,' +
      t + ' .role-badge.viewer,' + t + ' .pill.stopped,' + t + ' .badge.offline,' +
      t + ' .pass-toggle{background:' + p.hoverBg + ';color:var(--muted);border-color:var(--border)}';
    css += t + ' .step-btn:hover,' + t + ' .pass-toggle:hover{background:' + p.hoverBg + ';color:var(--text)}';
    css += t + ' .tab.active{background:var(--accent);border-color:var(--accent);color:#fff}';
    // Selected / highlighted rows and cards.
    css += t + ' .dev-card.selected{background:' + p.accentSoft + '}';
    css += t + ' .dev-card,.act-item,.track-item,.gf-item{border-color:var(--border)}';
    css += t + ' .speed-badge{background:' + p.accentSoft + '}';
    css += t + ' .speed-badge.zero{background:' + p.hoverBg + ';color:var(--muted)}';
    // Info / warning / danger soft banners.
    css += t + ' .hint-banner,' + t + ' #map-hint{background:' + p.infoSoft + ';border-color:' + p.infoBorder + ';color:' + p.infoText + '}';
    css += t + ' #draw-hint{background:' + p.panel2 + ';color:var(--muted);border-color:var(--border)}';
    css += t + ' #toast,.toast{background:' + p.toastBg + ';color:' + p.toastText + '}';
    // Text colors that were hardcoded dark.
    css += t + ' .track-time,' + t + ' #sidebar header,' + t + ' .gf-name,' +
      t + ' .imei,' + t + ' .info-list b{color:var(--text)}';
    css += t + ' .track-meta,' + t + ' #sidebar h2,' + t + ' .controls label,' +
      t + ' #empty,' + t + ' .empty,' + t + ' .hint-pill,' + t + ' .field .hint b{color:var(--muted)}';
    css += t + ' .info-list li{color:var(--text)}';
    // Auth.js user menu + modal on dark surfaces.
    css += t + ' .tp-user-menu a, ' + t + ' .tp-user-menu button{color:var(--text)}';
    css += t + ' .tp-user-menu a:hover,' + t + ' .tp-user-menu button:hover{background:' + p.hoverBg + ';color:var(--text)}';
    css += t + ' .tp-menu-head{border-color:var(--border)}';
    css += t + ' .tp-menu-head .role{color:var(--muted)}';
    css += t + ' .tp-field label{color:var(--muted)}';
    css += t + ' .tp-modal-actions .cancel{background:' + p.hoverBg + ';color:var(--text)}';
    return css;
  }

  // ---------------------------------------------------------------------------
  // Resolution + application.
  // ---------------------------------------------------------------------------
  function preference() {
    try {
      return window.localStorage.getItem(STORE_KEY) || '';
    } catch (e) {
      return '';
    }
  }

  function systemTheme() {
    try {
      return window.matchMedia('(prefers-color-scheme: dark)').matches ? 'dark' : 'light';
    } catch (e) {
      return 'light';
    }
  }

  function resolve() {
    var p = preference();
    var base = VALID.indexOf(p) >= 0 && p !== '' ? p : serverDefault;
    if (!base || base === 'auto') return systemTheme();
    return base;
  }

  function metaColor(theme) {
    var el = document.querySelector('meta[name="theme-color"]');
    var color = theme === 'light' ? '#0f172a' : theme === 'ocean' ? '#062033' : '#0b1220';
    if (el) el.setAttribute('content', color);
  }

  function apply(name) {
    var r = name && VALID.indexOf(name) >= 0 ? name : resolve();
    if (r === 'auto') r = systemTheme();
    current = r;
    document.documentElement.setAttribute('data-theme', r);
    metaColor(r);
    var detail = { theme: r, dark: r !== 'light' };
    for (var i = 0; i < listeners.length; i++) {
      try { listeners[i](detail); } catch (e) { /* ignore */ }
    }
    try {
      window.dispatchEvent(new CustomEvent('tp:theme', { detail: detail }));
    } catch (e) { /* ignore */ }
    return r;
  }

  function boot() {
    var style = document.createElement('style');
    style.id = 'tp-theme-vars';
    style.textContent = buildCss();
    document.head.appendChild(style);
    // Server default (public endpoint, no auth needed); apply instantly
    // with the local choice first so returning visitors never flash.
    apply();
    fetch('/api/settings/public', { credentials: 'same-origin' })
      .then(function (res) { return res.ok ? res.json() : {}; })
      .then(function (data) {
        var t = data && typeof data.theme === 'string' ? data.theme : 'auto';
        serverDefault = VALID.indexOf(t) >= 0 ? t : 'auto';
        apply();
      })
      .catch(function () { /* keep local/OS choice */ });
    try {
      var mq = window.matchMedia('(prefers-color-scheme: dark)');
      var onChange = function () {
        var p = preference();
        if (!p || p === 'auto') apply();
      };
      if (mq.addEventListener) mq.addEventListener('change', onChange);
      else if (mq.addListener) mq.addListener(onChange);
    } catch (e) { /* ignore */ }
  }

  window.TPTheme = {
    set: function (name) {
      var v = name && VALID.indexOf(name) >= 0 ? name : 'auto';
      try { window.localStorage.setItem(STORE_KEY, v === 'auto' ? 'auto' : v); } catch (e) { /* ignore */ }
      return apply(v);
    },
    clear: function () {
      try { window.localStorage.removeItem(STORE_KEY); } catch (e) { /* ignore */ }
      return apply();
    },
    preference: preference,
    current: function () { return current; },
    isDark: function () { return current !== 'light'; },
    onChange: function (cb) {
      if (typeof cb === 'function') listeners.push(cb);
    },
    mapStyle: function () {
      return current === 'light' ? null : DARK_MAP_STYLE;
    },
  };

  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', boot);
  } else {
    boot();
  }
})();
