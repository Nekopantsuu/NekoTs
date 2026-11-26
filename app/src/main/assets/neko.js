/*
 * NekoTs가 보고 있는 페이지에 넣는 스크립트.
 * 하는 일: 만화 그림을 찾아 앱에 번역을 요청하고, 돌아온 번역을 그림 위에 덮어 그린다.
 *
 * 사이트의 DOM은 건드리지 않는다 — 번역은 body 끝에 붙인 #neko-root 안에만 그리고,
 * 그림의 화면 위치를 재서 그 위에 겹쳐 놓는다. (그림을 감싸거나 형제로 끼워 넣으면 사이트의 CSS·스크립트가 깨진다.)
 *
 * __TOKEN__ 은 앱이 페이지를 열 때마다 새로 넣는 값이다. 광고 iframe 같은 다른 프레임이
 * NekoBridge를 불러 사용자의 번역 크레딧을 쓰지 못하게, 이 값이 맞는 요청만 앱이 받는다.
 */
(function () {
  if (window.__neko) { window.__neko.scan(); return; }

  var TOKEN = '__TOKEN__';
  // 이보다 작은 그림은 아이콘·썸네일·광고로 보고 건너뛴다 (화면 px / 원본 px)
  var MIN_SHOWN = 160, MIN_NATURAL = 280;
  // 번역 글자 크기 범위(px)
  var FONT_MIN = 9, FONT_MAX = 26;
  var BUBBLE_CSS = 'position:absolute;box-sizing:border-box;display:flex;align-items:center;justify-content:center;' +
    'text-align:center;padding:2px 4px;border-radius:10px;margin:0;border:0;' +
    'font-family:system-ui,-apple-system,"Noto Sans KR",sans-serif;font-weight:600;font-style:normal;' +
    'line-height:1.22;letter-spacing:-0.01em;word-break:keep-all;overflow-wrap:anywhere;white-space:pre-line;' +
    'transform:translate(-50%,-50%);text-shadow:none;';

  var enabled = false, shown = true, seq = 0, root = null, framePending = false;
  var items = new Map();   // 그림 요소 → 상태
  var byId = new Map();    // 요청 번호 → 상태

  function ensureRoot() {
    if (root && root.isConnected) return root;
    root = document.createElement('div');
    root.id = 'neko-root';
    root.style.cssText = 'position:absolute;left:0;top:0;width:0;height:0;z-index:2147483646;pointer-events:none;';
    (document.body || document.documentElement).appendChild(root);
    return root;
  }

  function srcOf(el) { return el.tagName === 'IMG' ? (el.currentSrc || el.src || '') : ''; }

  function isComicSized(el) {
    var r = el.getBoundingClientRect();
    if (r.width < MIN_SHOWN || r.height < MIN_SHOWN) return false;
    if (el.tagName === 'IMG') return el.complete && el.naturalWidth >= MIN_NATURAL && el.naturalHeight >= MIN_NATURAL;
    return el.width >= MIN_NATURAL && el.height >= MIN_NATURAL;
  }

  var observer = new IntersectionObserver(function (entries) {
    entries.forEach(function (entry) {
      var it = items.get(entry.target);
      if (!it) return;
      it.near = entry.isIntersecting;
      if (it.near) request(it);
    });
  }, { rootMargin: '120% 0px 120% 0px' });   // 화면 위아래로 한 화면 남짓 미리 번역해 둔다

  function track(el) {
    if (items.has(el)) return;
    items.set(el, { id: 0, el: el, state: 'idle', src: '', bubbles: [], layer: null, near: false, fitWidth: 0, error: '' });
    observer.observe(el);
  }

  function forget(it) {
    observer.unobserve(it.el);
    clear(it);
    items.delete(it.el);
  }

  function clear(it) {
    if (it.layer) { it.layer.remove(); it.layer = null; }
    byId.delete(it.id);
    it.state = 'idle'; it.bubbles = []; it.fitWidth = 0; it.error = '';
  }

  function request(it) {
    if (!enabled || it.state !== 'idle' || !it.near || !isComicSized(it.el)) return;
    it.id = ++seq;
    byId.set(it.id, it);
    it.src = srcOf(it.el);
    it.state = 'pending';
    render(it);
    // 주소가 있는 그림은 앱이 직접 받는다. canvas나 blob:/data: 그림은 여기서 픽셀을 꺼내 넘긴다.
    if (/^https?:/i.test(it.src)) NekoBridge.request(TOKEN, it.id, it.src, location.href);
    else exportImage(it.id);
  }

  function exportImage(id) {
    var it = byId.get(id);
    if (!it) return;
    try {
      var el = it.el;
      var w = el.naturalWidth || el.width, h = el.naturalHeight || el.height;
      var canvas = document.createElement('canvas');
      canvas.width = w; canvas.height = h;
      canvas.getContext('2d').drawImage(el, 0, 0, w, h);
      NekoBridge.data(TOKEN, id, canvas.toDataURL('image/jpeg', 0.9));
    } catch (e) {
      // 다른 서버의 그림을 그린 캔버스는 보안 규칙상 읽을 수 없다
      NekoBridge.exportFailed(TOKEN, id, String((e && e.name) || e));
    }
  }

  function badge(text, background, clickable) {
    var b = document.createElement('div');
    b.textContent = text;
    b.style.cssText = 'position:absolute;left:8px;top:8px;min-width:22px;height:22px;padding:0 7px;box-sizing:border-box;' +
      'border-radius:11px;display:flex;align-items:center;justify-content:center;color:#fff;' +
      'font:600 12px/1 system-ui,sans-serif;background:' + background + ';' +
      'pointer-events:' + (clickable ? 'auto' : 'none') + ';';
    return b;
  }

  function render(it) {
    if (!it.layer) {
      it.layer = document.createElement('div');
      it.layer.style.cssText = 'position:absolute;pointer-events:none;overflow:visible;';
      ensureRoot().appendChild(it.layer);
    }
    var layer = it.layer;
    layer.textContent = '';

    it.bubbles.forEach(function (b) {
      var d = document.createElement('div');
      d.textContent = b.t;
      d.style.cssText = BUBBLE_CSS +
        'left:' + ((b.x + b.w / 2) * 100) + '%;top:' + ((b.y + b.h / 2) * 100) + '%;' +
        'width:' + (b.w * 100) + '%;min-width:3.2em;min-height:' + (b.h * 100) + '%;' +
        'background:' + b.bg + ';color:' + b.fg + ';';
      d._box = b;
      layer.appendChild(d);
    });

    if (it.state === 'pending') {
      var dot = badge('', 'rgba(22,20,18,.62)', false);
      dot.style.width = '22px'; dot.style.padding = '0';
      var ring = document.createElement('div');
      ring.style.cssText = 'width:10px;height:10px;border-radius:50%;border:2px solid rgba(255,255,255,.35);border-top-color:#fff;box-sizing:border-box;';
      if (ring.animate) ring.animate([{ transform: 'rotate(0deg)' }, { transform: 'rotate(360deg)' }], { duration: 800, iterations: Infinity });
      dot.appendChild(ring);
      layer.appendChild(dot);
    } else if (it.state === 'failed') {
      var retry = badge('! 다시', '#E2702F', true);
      retry.addEventListener('click', function (e) {
        e.preventDefault(); e.stopPropagation();
        clear(it); request(it);
      }, true);
      layer.appendChild(retry);
    }

    it.fitWidth = 0;
    place(it);
  }

  // 글이 상자에 들어가도록 글자 크기를 줄인다. 그래도 넘치면 상자가 가운데를 기준으로 커진다.
  function fit(it, layerWidth, layerHeight) {
    Array.prototype.forEach.call(it.layer.children, function (d) {
      var b = d._box;
      if (!b) return;
      var boxW = Math.max(b.w * layerWidth, 1), boxH = Math.max(b.h * layerHeight, 1);
      var size = Math.sqrt(boxW * boxH / Math.max(b.t.length, 1)) * 0.82;
      size = Math.max(FONT_MIN, Math.min(FONT_MAX, Math.floor(size)));
      d.style.fontSize = size + 'px';
      while (size > FONT_MIN && d.offsetHeight > boxH + 1) {
        size -= 1;
        d.style.fontSize = size + 'px';
      }
    });
  }

  function place(it) {
    if (!it.layer) return;
    var r = it.el.getBoundingClientRect();
    var visible = enabled && shown && it.el.isConnected && r.width > 0 && r.height > 0;
    it.layer.style.display = visible ? 'block' : 'none';
    if (!visible) return;
    // root의 기준점이 사이트마다 다르다(body가 position:relative 등). 재서 뺀다.
    var origin = ensureRoot().getBoundingClientRect();
    var s = it.layer.style;
    s.left = (r.left - origin.left) + 'px';
    s.top = (r.top - origin.top) + 'px';
    s.width = r.width + 'px';
    s.height = r.height + 'px';
    if (Math.abs(r.width - it.fitWidth) > 0.5) {
      it.fitWidth = r.width;
      fit(it, r.width, r.height);
    }
  }

  function placeAll() {
    framePending = false;
    items.forEach(function (it) { if (it.layer) place(it); });
  }

  function schedule() {
    if (framePending) return;
    framePending = true;
    requestAnimationFrame(placeAll);
  }

  function scan() {
    var found = document.querySelectorAll('img,canvas');
    for (var i = 0; i < found.length; i++) track(found[i]);
    items.forEach(function (it) {
      if (!it.el.isConnected) { forget(it); return; }
      // 지연 로딩: 자리만 잡던 그림이 진짜 그림으로 바뀌면 처음부터 다시
      if (it.state !== 'idle' && it.el.tagName === 'IMG' && srcOf(it.el) !== it.src) clear(it);
      request(it);
    });
    schedule();
  }

  var scanTimer = 0;
  function scanSoon() {
    clearTimeout(scanTimer);
    scanTimer = setTimeout(scan, 200);
  }

  new MutationObserver(scanSoon).observe(document.documentElement, {
    childList: true, subtree: true, attributes: true, attributeFilter: ['src', 'srcset'],
  });
  document.addEventListener('load', function (e) { if (e.target && e.target.tagName === 'IMG') scanSoon(); }, true);
  // 안쪽 스크롤 영역(뷰어)을 쓰는 사이트는 스크롤할 때마다 위치가 바뀐다
  document.addEventListener('scroll', schedule, { capture: true, passive: true });
  window.addEventListener('resize', schedule);
  // 이벤트 없이 일어나는 변화(애니메이션으로 밀리는 레이아웃, 캔버스에 뒤늦게 그려지는 그림)를 따라잡는다
  setInterval(function () { if (enabled) scan(); }, 900);

  window.__neko = {
    scan: scan,
    exportImage: exportImage,

    setEnabled: function (on) {
      enabled = !!on;
      if (enabled) scan(); else placeAll();
    },

    // 번역은 그대로 두고 잠깐 원문을 본다
    setShown: function (on) { shown = !!on; placeAll(); },

    // 전부 지우고 다시 번역한다
    reset: function () {
      items.forEach(clear);
      if (enabled) scan();
    },

    apply: function (id, bubbles, done) {
      var it = byId.get(id);
      if (!it || it.state === 'idle') return;
      it.bubbles = it.bubbles.concat(bubbles);
      if (done) it.state = 'done';
      render(it);
    },

    fail: function (id, message) {
      var it = byId.get(id);
      if (!it) return;
      it.state = 'failed';
      it.error = message;
      render(it);
    },
  };

  scan();
})();
