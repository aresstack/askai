() => {
  // Page text of a read page (package D, 11 Dec 2026). Read only: the script changes nothing in the page, clicks
  // nothing and opens nothing. It starts from the browser's own innerText and changes it at two kinds of places only:
  //  - FOLD-OUT answers: text a closed <details>, an accordion, a tab or a hidden answer under a visible question
  //    keeps out of the rendering is read from the document and put right after its visible trigger;
  //  - CHROME: navigation, menus, pure link lists, link-dominated page headers/footers and consent layers are left out.
  // Everything else of the page is the element's own innerText, so a page without such places reads exactly as
  // before. All rules are about the page structure (tags, ARIA roles and attributes, link share); none names a site.
  const body = document.body;
  if (!body) {
    return { text: '', folds: 0, foldChars: 0, drops: 0, dropChars: 0, reasons: '' };
  }
  const base = body.innerText || '';
  const SKIP = new Set(['SCRIPT', 'STYLE', 'NOSCRIPT', 'TEMPLATE', 'SVG', 'CANVAS', 'IFRAME', 'OBJECT', 'EMBED',
    'LINK', 'META', 'HEAD', 'MATH', 'VIDEO', 'AUDIO', 'PICTURE', 'IMG', 'SOURCE', 'TRACK', 'MAP']);
  const CONTROL = new Set(['INPUT', 'SELECT', 'TEXTAREA', 'OPTION', 'OPTGROUP', 'BUTTON', 'DATALIST']);
  const BLOCK = new Set(['ADDRESS', 'ARTICLE', 'ASIDE', 'BLOCKQUOTE', 'CAPTION', 'DD', 'DETAILS', 'DIALOG', 'DIV',
    'DL', 'DT', 'FIELDSET', 'FIGCAPTION', 'FIGURE', 'FOOTER', 'FORM', 'H1', 'H2', 'H3', 'H4', 'H5', 'H6', 'HEADER',
    'HR', 'LI', 'MAIN', 'NAV', 'OL', 'P', 'PRE', 'SECTION', 'SUMMARY', 'TABLE', 'TBODY', 'TFOOT', 'THEAD', 'TR', 'UL']);
  const CHROME_CONTEXT = 'nav,[role=navigation],[role=menu],[role=menubar],dialog,[role=dialog],[role=alertdialog],'
    + '[aria-modal=true]';
  const NO_FOLD_ROLES = new Set(['listbox', 'menu', 'menubar', 'tooltip', 'dialog', 'alertdialog', 'combobox', 'tree',
    'navigation', 'search', 'banner', 'contentinfo']);
  const CONSENT = /cookie|consent|gdpr|(^|[\s_-])cmp([\s_-]|$)/i;
  const SCREEN_READER_ONLY = /(^|\s)(sr-only|visually-hidden|visuallyhidden|screen-reader-text|screenreader-only)(\s|$)/i;
  const MIN_FOLD_CHARS = 15;
  const MAX_FOLDS = 400;

  const norm = s => String(s || '').toLowerCase().replace(/[^\p{L}\p{N}]+/gu, ' ').trim();
  const baseNorm = norm(base);
  const styleOf = el => { try { return getComputedStyle(el); } catch (e) { return null; } };
  const rendered = el => {
    const cs = styleOf(el);
    if (!cs) { return true; }
    if (cs.display === 'none') { return false; }
    if (cs.display === 'contents') { return true; }
    if (typeof el.checkVisibility === 'function') { return el.checkVisibility(); }
    return el.getClientRects().length > 0;
  };
  const classOf = el => String(el.getAttribute('class') || '');
  const roleOf = el => String(el.getAttribute('role') || '').toLowerCase();
  const insideMainContent = el => !!el.closest('main,article,[role=main]');
  const pageFrame = el => {
    const frame = el.closest('header,footer,[role=banner],[role=contentinfo]');
    return !!frame && !frame.parentElement.closest('main,article,[role=main]');
  };
  const consentish = el => {
    for (let n = el, depth = 0; n && n !== body && depth < 12; n = n.parentElement, depth++) {
      if (CONSENT.test(String(n.id || '')) || CONSENT.test(classOf(n))) { return true; }
    }
    return false;
  };
  const chromeContext = el => !!el.closest(CHROME_CONTEXT) || pageFrame(el) || consentish(el);
  const linkChars = el => {
    let n = 0;
    for (const a of el.querySelectorAll('a[href]')) { n += norm(a.textContent).length; }
    return n;
  };
  const linkShare = (el, total) => total > 0 ? linkChars(el) / total : 0;

  // Hidden text of a not-rendered region, with block structure as single line breaks (a fold-out answer stays one
  // paragraph with its question); controls, scripts, icons and screen-reader-only labels are left out.
  const hiddenText = (root, skip) => {
    const parts = [];
    const rec = node => {
      for (const n of node.childNodes) {
        if (n === skip) { continue; }
        if (n.nodeType === 3) { parts.push(n.data.replace(/\s+/g, ' ')); continue; }
        if (n.nodeType !== 1) { continue; }
        const tag = n.tagName;
        if (SKIP.has(tag) || CONTROL.has(tag) || n.getAttribute('aria-hidden') === 'true'
          || SCREEN_READER_ONLY.test(classOf(n))) { continue; }
        if (tag === 'BR') { parts.push('\n'); continue; }
        if (tag === 'TD' || tag === 'TH') { rec(n); parts.push('\t'); continue; }
        const block = BLOCK.has(tag);
        if (block) { parts.push('\n'); }
        rec(n);
        if (block) { parts.push('\n'); }
      }
    };
    rec(root);
    return parts.join('').split('\n').map(l => l.replace(/[ \t ]+/g, ' ').trim()).filter(l => l).join('\n');
  };

  // Triggers that name the region they open: aria-controls, data-(bs-)target, an in-page href of a toggle.
  const triggerById = new Map();
  for (const t of body.querySelectorAll('[aria-controls],[data-target],[data-bs-target],a[href^="#"]')) {
    const ids = [];
    const toggle = (String(t.getAttribute('data-toggle') || '') + ' ' + String(t.getAttribute('data-bs-toggle') || '')
      + ' ' + roleOf(t)).toLowerCase();
    const opens = t.hasAttribute('aria-expanded') || /collapse|tab|pill|accordion|toggle/.test(toggle);
    const controls = String(t.getAttribute('aria-controls') || '').trim();
    if (controls && opens) { ids.push(...controls.split(/\s+/)); }
    for (const name of ['data-target', 'data-bs-target']) {
      const v = String(t.getAttribute(name) || '');
      if (v.startsWith('#') && opens) { ids.push(v.slice(1)); }
    }
    const href = String(t.getAttribute('href') || '');
    if (href.length > 1 && href.startsWith('#') && opens) { ids.push(href.slice(1)); }
    for (const id of ids) {
      if (id && !triggerById.has(id)) { triggerById.set(id, t); }
    }
  }
  const previousRendered = el => {
    for (let p = el.previousElementSibling; p; p = p.previousElementSibling) {
      if (SKIP.has(p.tagName)) { continue; }
      if (!rendered(p)) { continue; }
      return norm(p.innerText).length > 0 ? p : null;
    }
    return null;
  };
  const TRIGGER = 'h1,h2,h3,h4,h5,h6,dt,button,summary,[role=button],[role=tab],[aria-expanded]';
  // A visible question or header bar: a heading or button itself, a short block that is mostly one such element
  // (an accordion header wrapping its button), or a short block that ends in a question mark. A block that only
  // holds some buttons among other text (a form step) is none.
  const looksLikeTrigger = p => {
    if (p.matches(TRIGGER)) { return true; }
    const text = String(p.innerText || '').trim();
    const words = text.split(/\s+/).filter(w => w).length;
    if (words > 30) { return false; }
    const inner = p.querySelector(TRIGGER);
    if (inner && norm(inner.innerText).length * 2 >= norm(text).length) { return true; }
    return /\?\s*$/.test(text);
  };
  const foldReason = h => {
    if (NO_FOLD_ROLES.has(roleOf(h))) { return null; }
    if (h.id && triggerById.has(h.id)) {
      const t = triggerById.get(h.id);
      return rendered(t) && !chromeContext(t) ? 'aria' : null;
    }
    if (roleOf(h) === 'tabpanel') { return 'tab'; }
    if (h.getAttribute('hidden') === 'until-found') { return 'until-found'; }
    const labelled = String(h.getAttribute('aria-labelledby') || '').trim();
    if (labelled) {
      const t = document.getElementById(labelled.split(/\s+/)[0]);
      if (t && rendered(t) && !chromeContext(t)
        && (t.hasAttribute('aria-expanded') || t.tagName === 'BUTTON' || /^(button|tab)$/.test(roleOf(t)))) {
        return 'labelled';
      }
    }
    const p = previousRendered(h);
    return p && looksLikeTrigger(p) && !chromeContext(p) ? 'sibling' : null;
  };
  const seenFolds = new Set();
  const acceptFold = (region, skip) => {
    if (chromeContext(region)) { return null; }
    const text = hiddenText(region, skip);
    const n = norm(text);
    if (n.length < MIN_FOLD_CHARS || seenFolds.has(n) || baseNorm.includes(n)) { return null; }
    if (linkShare(region, norm(region.textContent).length) >= 0.6) { return null; }
    if (region.querySelector('input:not([type=hidden]),select,textarea') && n.length < 300) { return null; }
    seenFolds.add(n);
    return text;
  };
  const dropReason = el => {
    const tag = el.tagName;
    const role = roleOf(el);
    const total = norm(el.textContent).length;
    if (total === 0) { return null; }
    const cs = styleOf(el);
    const overlay = tag === 'DIALOG' || role === 'dialog' || role === 'alertdialog'
      || el.getAttribute('aria-modal') === 'true' || (cs && (cs.position === 'fixed' || cs.position === 'sticky'));
    if (overlay && total < 4000 && (consentish(el) || /cookie/i.test(el.textContent))) { return 'consent'; }
    // a dialog open over the page on load is a popup (newsletter, offer, sign-in), never the article
    if ((tag === 'DIALOG' || role === 'dialog' || role === 'alertdialog' || el.getAttribute('aria-modal') === 'true')
      && total < 4000) { return 'dialog'; }
    if (tag === 'NAV' || role === 'navigation' || role === 'menu' || role === 'menubar') {
      return linkShare(el, total) >= 0.5 ? 'navigation' : null;
    }
    if ((tag === 'HEADER' || tag === 'FOOTER' || role === 'banner' || role === 'contentinfo') && !insideMainContent(el)) {
      return linkShare(el, total) >= 0.6 ? 'frame' : null;
    }
    if (tag === 'UL' || tag === 'OL') {
      let items = 0;
      for (const li of el.children) {
        if (li.tagName !== 'LI') { continue; }
        const own = norm(li.textContent).length;
        if (own === 0) { continue; }
        if (linkChars(li) < own * 0.9) { return null; }
        items++;
      }
      return items >= 3 ? 'links' : null;
    }
    return null;
  };

  const units = new Map();
  const scan = el => {
    for (const c of el.children) {
      if (units.size >= MAX_FOLDS) { return; }
      if (SKIP.has(c.tagName)) { continue; }
      if (!rendered(c)) {
        if (el.tagName === 'DETAILS' || !foldReason(c)) { continue; }
        const text = acceptFold(c, null);
        if (text !== null) { units.set(c, { kind: 'fold', text: text, reason: foldReason(c) }); }
        continue;
      }
      if (c.tagName === 'DETAILS' && !c.open) {
        const summary = Array.from(c.children).find(k => k.tagName === 'SUMMARY') || null;
        const answer = acceptFold(c, summary);
        if (answer !== null) {
          const question = summary ? String(summary.innerText || '').trim() : '';
          units.set(c, { kind: 'details', text: question ? question + '\n' + answer : answer, reason: 'details' });
          continue;
        }
      }
      const drop = dropReason(c);
      if (drop) { units.set(c, { kind: 'drop', reason: drop }); continue; }
      scan(c);
    }
  };
  scan(body);

  let folds = 0, foldChars = 0, drops = 0, dropChars = 0;
  const reasons = {};
  for (const [el, u] of units) {
    reasons[u.reason] = (reasons[u.reason] || 0) + 1;
    if (u.kind === 'drop') { drops++; dropChars += String(el.innerText || '').length; }
    else { folds++; foldChars += u.text.length; }
  }
  // schema.org FAQ data (JSON-LD, also when a script put it in later): question and answer pairs whose answer the
  // page shows nowhere, because the page renders an answer only while it is open. Added after the page text.
  const faqData = () => {
    const pairs = [];
    const plain = html => {
      try { return new DOMParser().parseFromString(String(html || ''), 'text/html').body.textContent || ''; }
      catch (e) { return String(html || ''); }
    };
    const visit = (node, depth) => {
      if (!node || typeof node !== 'object' || depth > 6 || pairs.length >= MAX_FOLDS) { return; }
      if (Array.isArray(node)) { node.forEach(n => visit(n, depth + 1)); return; }
      const type = [].concat(node['@type'] || []).map(String);
      if (type.includes('Question')) {
        const answer = [].concat(node.acceptedAnswer || node.suggestedAnswer || [])[0];
        const q = plain(node.name).replace(/\s+/g, ' ').trim();
        const a = answer ? plain(answer.text).replace(/\s+/g, ' ').trim() : '';
        if (q && a) { pairs.push([q, a]); }
        return;
      }
      for (const k of ['@graph', 'mainEntity', 'hasPart', 'itemListElement']) { visit(node[k], depth + 1); }
    };
    for (const s of document.querySelectorAll('script[type="application/ld+json"]')) {
      try { visit(JSON.parse(s.textContent || ''), 0); } catch (e) { /* not JSON: ignore */ }
    }
    return pairs;
  };
  const appendFaqData = text => {
    const have = norm(text);
    const extra = [];
    for (const [q, a] of faqData()) {
      const n = norm(a);
      if (n.length < MIN_FOLD_CHARS || have.includes(n) || seenFolds.has(n)) { continue; }
      seenFolds.add(n);
      extra.push(q + '\n' + a);
    }
    return extra;
  };

  if (units.size === 0) {
    const extra = appendFaqData(base);
    if (extra.length === 0) {
      return { text: base, folds: 0, foldChars: 0, drops: 0, dropChars: 0, reasons: '' };
    }
    const chars = extra.reduce((n, e) => n + e.length, 0);
    return { text: base.replace(/\s+$/, '') + '\n\n' + extra.join('\n\n'), folds: extra.length, foldChars: chars,
      drops: 0, dropChars: 0, reasons: 'faq-data:' + extra.length };
  }

  // Compose: the ancestors of the changed places are walked, every other element contributes its own innerText.
  const ancestors = new Set();
  for (const el of units.keys()) {
    for (let p = el.parentElement; p && p !== body; p = p.parentElement) { ancestors.add(p); }
  }
  const breaksOf = el => {
    if (el.tagName === 'P') { return 2; }
    const cs = styleOf(el);
    const d = cs ? cs.display : 'block';
    if (d.startsWith('inline') || d === 'contents' || d.startsWith('ruby')) { return 0; }
    if (d === 'table-cell') { return -1; }
    return 1;
  };
  const items = [];
  const walk = el => {
    for (const n of el.childNodes) {
      if (n.nodeType === 3) {
        const cs = styleOf(el);
        if (!cs || cs.visibility === 'visible') { items.push(n.data.replace(/\s+/g, ' ')); }
        continue;
      }
      if (n.nodeType !== 1 || SKIP.has(n.tagName)) { continue; }
      const u = units.get(n);
      if (u) {
        if (u.kind === 'drop') { items.push(Math.max(1, breaksOf(n))); continue; }
        if (u.kind === 'fold') { items.push({ force: 1 }); items.push(u.text); items.push(2); continue; }
        items.push(2); items.push(u.text); items.push(2);
        continue;
      }
      const b = breaksOf(n);
      if (ancestors.has(n)) {
        items.push(Math.max(0, b)); walk(n); items.push(b === -1 ? '\t' : Math.max(0, b));
        continue;
      }
      if (!rendered(n)) { continue; }
      const t = String(n.innerText || '');
      if (b === -1) { items.push(t); items.push('\t'); }
      else if (b === 0) { items.push(t); }
      else { items.push(b); items.push(t); items.push(b); }
    }
  };
  walk(body);
  let out = '';
  let pending = 0, force = -1, started = false;
  for (const it of items) {
    if (typeof it === 'number') { pending = Math.max(pending, it); continue; }
    if (typeof it === 'object') { force = it.force; continue; }
    if (it === '') { continue; }
    if (it.trim() === '' && it !== '\t') {
      if (started && pending === 0 && force < 0) { out += ' '; }
      continue;
    }
    if (started) {
      const k = force >= 0 ? force : pending;
      if (k > 0) { out += '\n'.repeat(k); }
    }
    out += it;
    started = true; pending = 0; force = -1;
  }
  out = out.replace(/[ \t]+\n/g, '\n').replace(/\n[ \t]+/g, '\n').replace(/ {2,}/g, ' ').replace(/\n{3,}/g, '\n\n').trim();
  const extra = appendFaqData(out);
  if (extra.length > 0) {
    out += '\n\n' + extra.join('\n\n');
    folds += extra.length;
    foldChars += extra.reduce((n, e) => n + e.length, 0);
    reasons['faq-data'] = extra.length;
  }
  const reasonLine = Object.keys(reasons).sort().map(k => k + ':' + reasons[k]).join(',');
  return { text: out, folds: folds, foldChars: foldChars, drops: drops, dropChars: dropChars, reasons: reasonLine };
}
