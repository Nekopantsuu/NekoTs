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
  // 아래에 붙은 그림이 아직 안 떴을 때 그걸 기다려 주는 시간(ms). 넘으면 혼자 번역한다.
  var NEIGHBOR_WAIT = 2500;
  // 번역 글자 크기(px). 한 그림 안에서는 같은 크기로 쓰고(그림 너비에 비례), 자리가 좁은 말풍선만 줄인다.
  // FONT_MIN 아래로는 줄이지 않는다 — 자리가 모자라면 글이 자리 밖으로 조금 넘치는 편이 깨알 글씨보다 낫다.
  var FONT_MIN = 11, FONT_BASE_MIN = 12, FONT_BASE_MAX = 22, FONT_PER_WIDTH = 0.046;
  // 말풍선을 못 찾은 글(그림 위 효과음 등)은 모델이 준 상자를 이만큼 넓혀 덮는다 — 상자가 조금 어긋나도 원문이 가려지게
  var BOX_PAD = 0.08;
  var TEXT_CSS = 'position:absolute;box-sizing:border-box;display:flex;align-items:center;justify-content:center;' +
    'text-align:center;margin:0;padding:0;border:0;overflow:visible;' +
    'font-family:system-ui,-apple-system,"Noto Sans KR",sans-serif;font-weight:600;font-style:normal;' +
    'line-height:1.24;letter-spacing:-0.01em;word-break:keep-all;overflow-wrap:anywhere;white-space:pre-line;text-shadow:none;';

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
    });
    pumpSoon();
  }, { rootMargin: '30% 0px 250% 0px' });   // 읽어 내려갈 쪽으로 두 화면 반을 미리 번역해 둔다

  function track(el) {
    if (items.has(el)) return;
    items.set(el, { id: 0, el: el, state: 'idle', src: '', order: 0, waitingSince: 0, bubbles: [], layer: null, near: false, fitWidth: 0, error: '' });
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
    it.state = 'idle'; it.bubbles = []; it.fitWidth = 0; it.error = ''; it.waitingSince = 0;
  }

  // 웹툰 사이트는 긴 원고를 여러 장으로 잘라 빈틈없이 쌓는다. 자른 자리에 말풍선이 걸치면 대사가 반 토막 나므로
  // 바로 위(-1)·아래(+1)에 붙은 그림을 찾아 앱에 알려 준다(앱이 이어 붙여서 본다).
  function neighbor(it, direction) {
    var r = it.el.getBoundingClientRect(), found = null;
    items.forEach(function (other) {
      if (other === it || other.el.tagName !== 'IMG') return;
      var q = other.el.getBoundingClientRect();
      if (q.height < 1 || Math.abs(q.left - r.left) > 2 || Math.abs(q.width - r.width) > 2) return;
      var gap = direction > 0 ? q.top - r.bottom : r.top - q.bottom;
      if (Math.abs(gap) <= 2) found = other;
    });
    return found;
  }

  function loaded(it) {
    return it.el.complete && it.el.naturalWidth >= MIN_NATURAL && /^https?:/i.test(srcOf(it.el));
  }

  function request(it) {
    if (!enabled || it.state !== 'idle' || !it.near || !isComicSized(it.el)) return;
    var src = srcOf(it.el), direct = /^https?:/i.test(src);
    var above = direct ? neighbor(it, -1) : null, below = direct ? neighbor(it, 1) : null;
    if (below && !loaded(below)) {
      // 지연 로딩으로 아래 그림이 아직 없다. 잠깐 기다리면(주기적으로 다시 불린다) 잘린 말풍선을 온전히 볼 수 있다.
      it.waitingSince = it.waitingSince || Date.now();
      if (Date.now() - it.waitingSince < NEIGHBOR_WAIT) return;
      below = null;
    }
    if (above && !loaded(above)) above = null;

    it.id = ++seq;
    byId.set(it.id, it);
    it.src = src;
    it.order = Math.round(it.el.getBoundingClientRect().top + (window.pageYOffset || 0));
    it.state = 'pending';
    render(it);
    // 주소가 있는 그림은 앱이 직접 받는다. canvas나 blob:/data: 그림은 여기서 픽셀을 꺼내 넘긴다.
    if (direct) {
      NekoBridge.request(TOKEN, it.id, it.order, src, location.href, above ? srcOf(above.el) : '', below ? srcOf(below.el) : '');
    } else exportImage(it.id);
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
      NekoBridge.data(TOKEN, id, it.order, canvas.toDataURL('image/jpeg', 0.9));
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
      layer.appendChild(coverOf(b));
      // 글은 따로 얹는다: 덮개는 말풍선 모양대로 자르지만 글은 잘리면 안 된다
      var d = document.createElement('div');
      var span = document.createElement('span');
      span.textContent = b.t;
      d.appendChild(span);
      d.style.cssText = TEXT_CSS + 'left:' + (b.x * 100) + '%;top:' + (b.y * 100) + '%;' +
        'width:' + (b.w * 100) + '%;height:' + (b.h * 100) + '%;color:' + b.fg + ';';
      d._box = b;
      d._cover = layer.lastChild;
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

  // 원문을 지우는 덮개. 말풍선을 찾았으면 그 안쪽 모양(다각형) 그대로, 못 찾았으면 넓힌 상자.
  function coverOf(b) {
    var c = document.createElement('div');
    // 바탕이 한 색이 아니면 앱이 잰 색 모눈(작은 그림)을 덮개 크기로 늘여 깐다 — 그러데이션과 이어져 보인다
    // 그 그림은 TONE_GRID(7)개씩의 점이고 첫 점·끝 점이 덮는 범위의 가장자리 색이다. 점의 가운데가 가장자리에 오도록
    // 7/6배로 늘여 가운데에 맞춘다(그냥 100%로 깔면 가장자리 색이 반 칸 안쪽 색이 되어 테두리가 비쳐 보인다).
    var paint = b.img ? b.bg + ' url(' + b.img + ') center / 116.667% 116.667% no-repeat' : b.bg;
    var css = 'position:absolute;margin:0;padding:0;border:0;background:' + paint + ';';
    if (b.cover && b.cover.length >= 6) {
      var minX = 1, minY = 1, maxX = 0, maxY = 0, i;
      for (i = 0; i < b.cover.length; i += 2) {
        minX = Math.min(minX, b.cover[i]); maxX = Math.max(maxX, b.cover[i]);
        minY = Math.min(minY, b.cover[i + 1]); maxY = Math.max(maxY, b.cover[i + 1]);
      }
      var w = Math.max(maxX - minX, 1e-6), h = Math.max(maxY - minY, 1e-6), points = [];
      for (i = 0; i < b.cover.length; i += 2) {
        points.push(((b.cover[i] - minX) / w * 100).toFixed(2) + '% ' + ((b.cover[i + 1] - minY) / h * 100).toFixed(2) + '%');
      }
      css += 'left:' + (minX * 100) + '%;top:' + (minY * 100) + '%;width:' + (w * 100) + '%;height:' + (h * 100) + '%;' +
        'clip-path:polygon(' + points.join(',') + ');-webkit-clip-path:polygon(' + points.join(',') + ');';
    } else {
      css += 'left:' + ((b.x - b.w * BOX_PAD) * 100) + '%;top:' + ((b.y - b.h * BOX_PAD) * 100) + '%;' +
        'width:' + (b.w * (1 + BOX_PAD * 2) * 100) + '%;height:' + (b.h * (1 + BOX_PAD * 2) * 100) + '%;' +
        'border-radius:8px;';
    }
    c.style.cssText = css;
    return c;
  }

  // 글자 크기: 그림마다 정한 기본 크기로 쓰고, 자리에 안 들어가는 글만 들어갈 때까지 줄인다.
  // (자리 크기에 맞춰 키우면 말풍선마다 글자 크기가 제각각이 된다.)
  function fit(it, layerWidth, layerHeight) {
    var base = Math.round(Math.max(FONT_BASE_MIN, Math.min(FONT_BASE_MAX, layerWidth * FONT_PER_WIDTH)));
    Array.prototype.forEach.call(it.layer.children, function (d) {
      var b = d._box;
      if (!b) return;
      var span = d.firstChild;
      var boxW = Math.max(b.w * layerWidth, 1), boxH = Math.max(b.h * layerHeight, 1);
      var size = base;
      d.style.fontSize = size + 'px';
      while (size > FONT_MIN && (span.offsetHeight > boxH + 1 || span.offsetWidth > boxW + 1)) {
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
    tuckSoon();
  }

  // 번역은 페이지의 맨 위 층에 그리므로, 그대로 두면 사이트의 고정 메뉴(위쪽 제목 줄, 아래쪽 이전·다음 화 줄)까지 덮는다.
  // 그림이 그런 메뉴에 가려진 자리의 번역은 숨긴다. 우리 층은 pointer-events:none 이라 elementFromPoint가
  // 번역을 건너뛰고 "그 자리에서 사이트가 맨 위에 그린 것"을 알려 준다.
  function coveredBySiteMenu(hit, image) {
    if (!hit || hit === image || image.contains(hit) || hit.contains(image)) return false;
    for (var e = hit; e && e !== document.body && e !== document.documentElement; e = e.parentElement) {
      var position = getComputedStyle(e).position;
      if (position !== 'fixed' && position !== 'sticky') continue;
      if (e.contains(image)) return false;          // 그림을 품은 고정 뷰어는 메뉴가 아니다
      var r = e.getBoundingClientRect();
      // 화면을 거의 다 덮는 투명 판(탭 영역 등)은 메뉴로 보지 않는다
      return r.width * r.height < window.innerWidth * window.innerHeight * 0.6;
    }
    return false;
  }

  function tuck() {
    tuckTimer = 0;
    if (!enabled || !shown) return;
    items.forEach(function (it) {
      if (!it.layer || it.layer.style.display === 'none') return;
      Array.prototype.forEach.call(it.layer.children, function (d) {
        if (!d._box) return;
        var r = d.getBoundingClientRect();
        var x = r.left + r.width / 2, y = r.top + r.height / 2;
        if (x < 0 || y < 0 || x > window.innerWidth || y > window.innerHeight) return;   // 화면 밖은 볼 필요 없다
        var value = coveredBySiteMenu(document.elementFromPoint(x, y), it.el) ? 'hidden' : 'visible';
        d.style.visibility = value;
        d._cover.style.visibility = value;
      });
    });
  }

  var tuckTimer = 0;
  function tuckSoon() {
    if (!tuckTimer) tuckTimer = setTimeout(tuck, 80);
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
    });
    pump();
    schedule();
  }

  // 번역 요청은 앱에서 들어간 순서대로 처리된다. 그래서 지금 보이는 그림 → 그 아래(곧 읽을 것) → 위(지나온 것)
  // 순서로 보낸다. 페이지에 놓인 순서대로 보내면 화면 위쪽의 이미 지나간 그림부터 번역하느라 보고 있는 그림이 늦어진다.
  function urgency(it) {
    var r = it.el.getBoundingClientRect(), vh = window.innerHeight;
    if (r.bottom > 0 && r.top < vh) return 0;
    return r.top >= vh ? 1 + (r.top - vh) : 1e7 - r.bottom;
  }

  function pump() {
    pumpTimer = 0;
    if (!enabled) return;
    var waiting = [];
    items.forEach(function (it) { if (it.state === 'idle' && it.near) waiting.push(it); });
    waiting.sort(function (a, b) { return urgency(a) - urgency(b); }).forEach(request);
  }

  var pumpTimer = 0;
  function pumpSoon() {
    if (!pumpTimer) pumpTimer = setTimeout(pump, 0);
  }

  // 자른 자리에 걸친 대사를 이웃한 두 그림이 각자 번역해 두 번 그리는 일이 있다: 한쪽은 말풍선을 제대로 찾고,
  // 다른 쪽은 못 찾아 엉뚱한 자리(그림 위)에 그린다. 글이 거의 같은 짝이 있으면 자리를 덜 믿을 만한 쪽을 지운다.
  // 번역은 부를 때마다 조금씩 달라지므로 글자 두 개씩의 조각이 얼마나 겹치는지로 견준다.
  function pairsOf(text) {
    var bare = text.replace(/[\s.,!?…~"'“”‘’·\-]/g, ''), set = {}, count = 0;
    for (var i = 0; i < bare.length - 1; i++) {
      var pair = bare.substr(i, 2);
      if (!set[pair]) { set[pair] = 1; count++; }
    }
    return { set: set, count: count };
  }

  function sameLine(a, b) {
    var A = pairsOf(a), B = pairsOf(b), common = 0;
    if (!A.count || !B.count) return false;
    for (var pair in A.set) if (B.set[pair]) common++;
    return common / Math.min(A.count, B.count) >= 0.6;
  }

  function dropEchoes(it) {
    var nearby = [it, neighbor(it, -1), neighbor(it, 1)].filter(Boolean), changed = [];
    nearby.forEach(function (holder) {
      var kept = holder.bubbles.filter(function (b) {
        // 같은 글이 더 믿을 만한 자리(q가 높은)에 이미 있으면 이쪽을 지운다
        return !nearby.some(function (other) {
          return other.bubbles.some(function (o) { return o !== b && (o.q || 0) > (b.q || 0) && sameLine(o.t, b.t); });
        });
      });
      if (kept.length !== holder.bubbles.length) { holder.bubbles = kept; changed.push(holder); }
    });
    return changed;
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
      dropEchoes(it).forEach(function (other) { if (other !== it) render(other); });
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
