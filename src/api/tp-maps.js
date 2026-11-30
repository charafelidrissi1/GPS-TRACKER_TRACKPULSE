/* TrackPulse free-maps toolkit (Leaflet + OpenStreetMap).
 *
 * Used when Settings → Maps → provider is `osm` (the default: no key, no
 * billing, no quota). Provides OSM standard tiles (CSS-inverted for dark
 * themes), an Esri satellite toggle, a rotating navigation-cursor marker,
 * and a Map/Satellite toggle. Requires /leaflet.js + /leaflet.css before
 * this file.
 *
 * Attribution (required by the tile providers) is shown on every map.
 */
(function () {
  'use strict';

  var OSM_URL = 'https://tile.openstreetmap.org/{z}/{x}/{y}.png';
  var OSM_ATTR = '&copy; <a href="https://www.openstreetmap.org/copyright">OpenStreetMap</a> contributors';
  var SAT_URL = 'https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/{z}/{y}/{x}';
  var SAT_ATTR = 'Imagery &copy; <a href="https://www.esri.com/">Esri</a> &amp; contributors';

  function isDark() {
    try {
      return window.TPTheme ? TPTheme.isDark() : false;
    } catch (e) {
      return false;
    }
  }

  function baseUrl() {
    return OSM_URL;
  }

  function baseAttr() {
    return OSM_ATTR;
  }

  function arrowSvg(color, size) {
    size = size || 34;
    // Same cursor as the Google-Symbol arrow: pointing north, spun by GPS.
    return '<svg width="' + size + '" height="' + size + '" viewBox="-24 -24 48 48">' +
      '<path d="M 0,-20 L 12,12 L 0,6 L -12,12 Z" fill="' + color +
      '" stroke="#ffffff" stroke-width="2.5" stroke-linejoin="round"/></svg>';
  }

  function arrowIcon(color, heading, size) {
    size = size || 34;
    var half = size / 2;
    return window.L.divIcon({
      className: 'tp-arrow-wrap',
      html: '<div class="tp-arrow" style="width:' + size + 'px;height:' + size + 'px;transform: rotate(' +
        (Number(heading) || 0) + 'deg)">' + arrowSvg(color, size) + '</div>',
      iconSize: [size, size],
      iconAnchor: [half, half],
    });
  }

  function setHeading(marker, heading) {
    var deg = Number(heading) || 0;
    try {
      var el = typeof marker.getElement === 'function' ? marker.getElement() : null;
      var inner = el ? el.querySelector('.tp-arrow') : null;
      if (inner) {
        inner.style.transform = 'rotate(' + deg + 'deg)';
        return;
      }
    } catch (e) { /* fall through */ }
    try {
      marker.setIcon(arrowIcon(marker.__tpColor || '#14b8a6', deg, marker.__tpSize || 34));
    } catch (e) { /* ignore */ }
  }

  function makeMarker(color) {
    return function (latlng, opts) {
      opts = opts || {};
      var m = window.L.marker(latlng, {
        icon: arrowIcon(opts.color || color, opts.heading || 0, opts.size || 34),
        title: opts.title || '',
      });
      m.__tpColor = opts.color || color;
      m.__tpSize = opts.size || 34;
      return m;
    };
  }

  function satLabel(isSat) {
    try {
      if (window.TPLang) return isSat ? window.TPLang.t('cmn.sat_sat') : window.TPLang.t('cmn.map_sat');
    } catch (e) { /* ignore */ }
    return isSat ? 'Sat' : 'Map';
  }

  function addSatToggle(map, layers) {
    var Ctl = window.L.Control.extend({
      options: { position: 'topright' },
      onAdd: function () {
        var div = window.L.DomUtil.create('div', 'tp-sat-toggle');
        div.innerHTML = '<button type="button" data-tp-sat="map" class="on">' + satLabel(false) + '</button>' +
          '<button type="button" data-tp-sat="sat">' + satLabel(true) + '</button>';
        var btns = div.querySelectorAll('button');
        function paint() {
          var cur = map.__tpSat ? 'sat' : 'map';
          for (var i = 0; i < btns.length; i++) {
            btns[i].classList.toggle('on', btns[i].getAttribute('data-tp-sat') === cur);
          }
        }
        for (var i = 0; i < btns.length; i++) {
          (function (b) {
            window.L.DomEvent.on(b, 'click', function (e) {
              window.L.DomEvent.stop(e);
              var want = b.getAttribute('data-tp-sat');
              if (want === 'sat' && !map.__tpSat) {
                map.removeLayer(layers.base);
                layers.sat.addTo(map);
                map.__tpSat = true;
              } else if (want === 'map' && map.__tpSat) {
                map.removeLayer(layers.sat);
                layers.base.addTo(map);
                map.__tpSat = false;
              }
              paint();
            });
          })(btns[i]);
        }
        paint();
        if (window.TPLang && typeof window.TPLang.onChange === 'function') {
          window.TPLang.onChange(function () {
            for (var j = 0; j < btns.length; j++) {
              var isSat = btns[j].getAttribute('data-tp-sat') === 'sat';
              btns[j].textContent = satLabel(isSat);
            }
            paint();
          });
        }
        return div;
      },
    });
    map.addControl(new Ctl());
  }

  function create(el, opts) {
    opts = opts || {};
    var map = window.L.map(el, {
      zoomControl: opts.zoomControl !== false,
      attributionControl: true,
      worldCopyJump: true,
    }).setView(opts.center || [52.52, 13.405], opts.zoom || 10);
    var base = window.L.tileLayer(baseUrl(), {
      maxZoom: 19,
      attribution: baseAttr(),
    }).addTo(map);
    var sat = window.L.tileLayer(SAT_URL, { maxZoom: 19, attribution: SAT_ATTR });
    map.__tpBase = base;
    map.__tpSatLayer = sat;
    map.__tpSat = false;

    var refreshTiles = function () {
      var dark = isDark();
      // Dark mode reuses the same free OSM tiles with a CSS invert filter
      // (applied to the tile pane only, never to markers or vectors).
      var el = map.getContainer();
      if (el && el.classList) el.classList.toggle('tp-dark-tiles', !!dark);
    };
    refreshTiles();
    if (window.TPTheme && typeof TPTheme.onChange === 'function') {
      TPTheme.onChange(refreshTiles);
    }
    if (opts.satToggle !== false) {
      addSatToggle(map, { base: base, sat: sat });
    }
    return map;
  }

  function css() {
    return '.tp-arrow-wrap{background:none;border:none}' +
      '.tp-arrow{width:34px;height:34px;transition:transform .3s ease}' +
      '.tp-sat-toggle{background:#fff;border:1px solid #cbd5e1;border-radius:8px;overflow:hidden;box-shadow:0 1px 4px rgba(15,23,42,.25)}' +
      '.tp-sat-toggle button{border:0;background:#fff;color:#334155;font:700 .72rem system-ui,sans-serif;padding:6px 10px;cursor:pointer}' +
      '.tp-sat-toggle button.on{background:#2563eb;color:#fff}' +
      '.tp-dark-tiles .leaflet-tile-pane{filter:invert(1) hue-rotate(180deg) brightness(.94) contrast(.92)}';
  }

  function ensureCss() {
    if (document.getElementById('tp-maps-css')) return;
    var style = document.createElement('style');
    style.id = 'tp-maps-css';
    style.textContent = css();
    document.head.appendChild(style);
  }

  window.TPMaps = {
    create: function (el, opts) {
      if (!window.L) throw new Error('Leaflet failed to load (/leaflet.js).');
      ensureCss();
      return create(el, opts || {});
    },
    arrowIcon: arrowIcon,
    setHeading: setHeading,
    makeMarker: makeMarker,
    isDark: isDark,
  };
})();
