() => {
  // Page text of a read page (package D, 11 Dec 2026). Read only: the script changes nothing in the page, clicks
  // nothing and opens nothing. It starts from the browser's own innerText and changes it at two kinds of places only:
  //  - FOLD-OUT answers: text a closed <details>, an accordion, a tab or a hidden answer under a visible question
  //    keeps out of the rendering is read from the document and put right after its visible trigger;
  //  - CHROME: navigation, menus, pure link lists, link-dominated page headers/footers and consent layers are left out,
  //    with the name of a left-out list ("Rechtliches") and links or headings kept out of sight (a skip link);
  //  - FAQ data: answers of schema.org FAQ data the page shows nowhere go after their question.
  // Everything else of the page is the element's own innerText, so a page without such places reads exactly as
  // before. All rules are about the page structure (tags, ARIA roles and attributes, link share); none names a site.
  // Guards: nothing holding the main content, a top heading or 40 % of the page text is ever left out, and when the
  // left-out parts add up to more than 60 % of the page, nothing is left out at all.
  const body = document.body;
  if (!body) {
    return { text: '', folds: 0, foldChars: 0, drops: 0, dropChars: 0, reasons: '' };
  }
  const base = body.innerText || '';
  // the page's own scripts may replace Array.from (older libraries do): lists are copied by iteration
  const listOf = items => { const out = []; for (const x of items) { out.push(x); } return out; };
  // tagName is upper case for HTML elements but lower case for inline SVG and MathML: compare upper case
  const tagOf = n => String(n.tagName || '').toUpperCase();
  const SKIP = new Set(['SCRIPT', 'STYLE', 'NOSCRIPT', 'TEMPLATE', 'SVG', 'CANVAS', 'IFRAME', 'OBJECT', 'EMBED',
    'LINK', 'META', 'HEAD', 'MATH', 'VIDEO', 'AUDIO', 'PICTURE', 'IMG', 'SOURCE', 'TRACK', 'MAP']);
  // form controls hold no page text; a BUTTON is no control here: an accordion question is often a button
  const CONTROL = new Set(['INPUT', 'SELECT', 'TEXTAREA', 'OPTION', 'OPTGROUP', 'DATALIST']);
  const BLOCK = new Set(['ADDRESS', 'ARTICLE', 'ASIDE', 'BLOCKQUOTE', 'BUTTON', 'CAPTION', 'DD', 'DETAILS', 'DIALOG',
    'DIV', 'DL', 'DT', 'FIELDSET', 'FIGCAPTION', 'FIGURE', 'FOOTER', 'FORM', 'H1', 'H2', 'H3', 'H4', 'H5', 'H6',
    'HEADER', 'HR', 'LI', 'MAIN', 'NAV', 'OL', 'P', 'PRE', 'SECTION', 'SUMMARY', 'TABLE', 'TBODY', 'TFOOT', 'THEAD',
    'TR', 'UL']);
  // a hidden element inside these flows inline with the sentence or row around it: its fold goes after the block
  const INLINE_HOST = new Set(['P', 'H1', 'H2', 'H3', 'H4', 'H5', 'H6', 'CAPTION', 'DT', 'LABEL', 'SUMMARY', 'TD',
    'TH']);
  const TABLE_PART = new Set(['TD', 'TH', 'TR', 'TBODY', 'THEAD', 'TFOOT', 'CAPTION']);
  // elements that flow inside a line of text: hidden, such an element still belongs to the sentence around it
  const PHRASING = new Set(['SPAN', 'A', 'ABBR', 'B', 'BDI', 'BDO', 'CITE', 'CODE', 'DATA', 'DFN', 'EM', 'I', 'KBD',
    'MARK', 'Q', 'S', 'SAMP', 'SMALL', 'STRONG', 'SUB', 'SUP', 'TIME', 'U', 'VAR', 'INS', 'DEL', 'FONT']);
  // a header or footer is the page's own banner or footer only outside these (else it belongs to a section, a quote)
  const SECTIONING = 'article,aside,main,nav,section,blockquote,figure,[role=main]';
  const TAB_LIST = '[role=tablist],[role=tab],[data-toggle=tab],[data-bs-toggle=tab],[data-toggle=pill],'
    + '[data-bs-toggle=pill]';
  const CHROME_CONTEXT = 'nav,[role=navigation],[role=menu],[role=menubar],dialog,[role=dialog],[role=alertdialog],'
    + '[aria-modal=true]';
  const POPUP_CONTEXT = 'dialog,[role=dialog],[role=alertdialog],[aria-modal=true]';
  const NO_FOLD_ROLES = new Set(['listbox', 'menu', 'menubar', 'tooltip', 'dialog', 'alertdialog', 'combobox', 'tree',
    'navigation', 'search', 'banner', 'contentinfo']);
  // ids and classes of consent layers ('cmp' is no such mark: component libraries prefix every class with it)
  const CONSENT = /cookie|consent|gdpr|onetrust|usercentrics|didomi/i;
  // what a consent layer says (a fixed box that merely mentions cookies, a recipe or a product, is none)
  const CONSENT_WORDS = /akzeptier|zustimm|einwillig|ablehn|einverstanden|accept|agree|reject|consent|einstellungen|settings/i;
  const SCREEN_READER_ONLY = /(^|\s)(sr-only|visually-hidden|visuallyhidden|screen-reader-text|screenreader-only|aural)(\s|$)/i;
  // a question mark at the end, also before the sign of a toggle ("Was kostet das?" + "+" or a chevron)
  const QUESTION_END = /\?\s*[^\p{L}\p{N}\s]{0,2}\s*$/u;
  const MIN_FOLD_CHARS = 15;   // a fold found by the page layout alone
  const MIN_ANSWER_CHARS = 2;  // an answer behind its own question or trigger ("13 Euro.", "Ja, mit eID.")
  const MAX_FOLDS = 400;

  const norm = s => String(s || '').toLowerCase().replace(/[^\p{L}\p{N}]+/gu, ' ').trim();
  const baseNorm = norm(base);
  const baseWords = ' ' + baseNorm + ' ';
  const shownLength = new Map();
  const shownChars = el => {
    let n = shownLength.get(el);
    if (n === undefined) { n = norm(el.innerText).length; shownLength.set(el, n); }
    return n;
  };
  const styleOf = el => { try { return getComputedStyle(el); } catch (e) { return null; } };
  // Shown, judged by the element's own style: enough where its parent is known to be shown (the scan and the
  // composition only go down through shown elements). hidden=until-found and collapsed panels keep their box but
  // show nothing of their content.
  const shownHere = el => {
    const cs = styleOf(el);
    if (!cs) { return true; }
    const display = cs.display;
    if (display === 'none') { return false; }
    if (display === 'contents') { return true; }
    const visibility = cs.visibility;
    return visibility !== 'hidden' && visibility !== 'collapse' && cs.contentVisibility !== 'hidden';
  };
  // a child of a shadow host that no slot takes has no computed display: it is no part of the page
  const displayed = el => { const cs = styleOf(el); return !cs || (cs.display !== 'none' && cs.display !== ''); };
  // Shown anywhere in the page (a trigger elsewhere): its ancestors count too.
  const rendered = el => {
    if (!shownHere(el)) { return false; }
    const cs = styleOf(el);
    if (cs && cs.display === 'contents') { return true; }
    if (typeof el.checkVisibility === 'function') { return el.checkVisibility(); }
    return el.getClientRects().length > 0;
  };
  // an element with a computed display at all (none included): a child of a shadow host that no slot takes has none
  const displayedOrHidden = el => { const cs = styleOf(el); return !cs || cs.display !== ''; };
  const inlineish = el => { const cs = styleOf(el); return !!cs && String(cs.display || '').startsWith('inline'); };
  const classOf = el => String(el.getAttribute('class') || '');
  const roleOf = el => String(el.getAttribute('role') || '').toLowerCase();
  const insideMainContent = el => !!el.closest('main,article,[role=main]');
  // the page's banner or footer: a header or footer outside any section or quote, or the explicit roles
  const pageLevelFrame = el => {
    const tag = tagOf(el);
    if (tag === 'HEADER' || tag === 'FOOTER') { return !el.parentElement || !el.parentElement.closest(SECTIONING); }
    const role = roleOf(el);
    return (role === 'banner' || role === 'contentinfo')
      && !(el.parentElement && el.parentElement.closest('main,article,[role=main]'));
  };
  const pageFrame = el => {
    for (let f = el.closest('header,footer,[role=banner],[role=contentinfo]'); f;
      f = f.parentElement ? f.parentElement.closest('header,footer,[role=banner],[role=contentinfo]') : null) {
      if (pageLevelFrame(f)) { return true; }
    }
    return false;
  };
  // inside an element marked as a consent layer; a large marked wrapper (a state class on the page wrapper) is none
  const consentVerdict = new Map();
  const consentish = el => {
    for (let n = el, depth = 0; n && n !== body && depth < 12; n = n.parentElement, depth++) {
      if (CONSENT.test(String(n.id || '')) || CONSENT.test(classOf(n))) {
        let small = consentVerdict.get(n);
        if (small === undefined) {
          small = !n.querySelector('main,article,[role=main],h1') && norm(n.textContent).length < 4000;
          consentVerdict.set(n, small);
        }
        return small;
      }
    }
    return false;
  };
  const chromeContext = el => !!el.closest(CHROME_CONTEXT) || pageFrame(el) || consentish(el);
  // a tab of a tab widget is no menu entry, even where the tab list sits in a <nav>
  const tabish = t => roleOf(t) === 'tab' || /(^|\s)(tab|pill)(\s|$)/i.test(String(t.getAttribute('data-toggle') || '')
    + ' ' + String(t.getAttribute('data-bs-toggle') || '')) || !!t.closest('[role=tablist]');
  const triggerChrome = t => tabish(t) ? !!t.closest(POPUP_CONTEXT) || consentish(t) : chromeContext(t);
  // a link to another page that also opens a panel is a menu entry with its flyout, not a question
  const linkTrigger = t => {
    if (tagOf(t) !== 'A') { return false; }
    const href = String(t.getAttribute('href') || '').trim();
    return href !== '' && !href.startsWith('#') && !/^javascript:/i.test(href);
  };
  // links to call or mail are contact data, not navigation
  const linkChars = el => {
    let n = 0;
    for (const a of el.querySelectorAll('a[href]')) {
      const href = String(a.getAttribute('href') || '').trim().toLowerCase();
      if (href.startsWith('tel:') || href.startsWith('mailto:')) { continue; }
      n += norm(a.textContent).length;
    }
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
        const tag = tagOf(n);
        if (SKIP.has(tag) || CONTROL.has(tag) || SCREEN_READER_ONLY.test(classOf(n))) { continue; }
        // aria-hidden marks icons, and also the closed panels inside a closed region: only icons are left out
        if (n.getAttribute('aria-hidden') === 'true' && norm(n.textContent).length < 3) { continue; }
        if (tag === 'BR') { parts.push('\n'); continue; }
        if (tag === 'TD' || tag === 'TH') { parts.push(' '); rec(n); parts.push('\t'); continue; }
        let block = BLOCK.has(tag);
        if (!block) {
          // a span or custom element shown as a block (label and value lines) is a line of its own
          const cs = styleOf(n);
          const display = cs ? String(cs.display || '') : '';
          block = display !== '' && display !== 'none' && display !== 'contents' && !display.startsWith('inline');
        }
        if (block) { parts.push('\n'); }
        rec(n);
        if (block) { parts.push('\n'); }
      }
    };
    rec(root);
    return parts.join('').split('\n').map(l => l.replace(/[ \t ]+/g, ' ').trim()).filter(l => l).join('\n');
  };
  const lineOf = el => String(el.innerText || '').replace(/\s+/g, ' ').trim();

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
  const TRIGGER = 'h1,h2,h3,h4,h5,h6,dt,button,summary,[role=button],[role=tab],[aria-expanded]';
  // A visible question or header bar: a heading or button itself, a short block that is mostly one such element
  // (an accordion header wrapping its button), or a short block that ends in a question mark. A block that only
  // holds some buttons among other text (a form step) is none.
  const looksLikeTrigger = p => {
    if (p.matches(TRIGGER)) { return true; }
    if (shownChars(p) > 400) { return false; }
    const text = String(p.innerText || '').trim();
    const words = text.split(/\s+/).filter(w => w).length;
    if (words > 30) { return false; }
    const inner = p.querySelector(TRIGGER);
    if (inner && norm(inner.innerText).length * 2 >= norm(text).length) { return true; }
    return QUESTION_END.test(text);
  };
  const nextElement = el => {
    for (let n = el.nextElementSibling; n; n = n.nextElementSibling) { if (!SKIP.has(tagOf(n))) { return n; } }
    return null;
  };
  const previousElement = el => {
    for (let n = el.previousElementSibling; n; n = n.previousElementSibling) { if (!SKIP.has(tagOf(n))) { return n; } }
    return null;
  };
  // Why a not-rendered region folds out: {reason, trigger} with reason 'aria', 'tab', 'until-found' or 'labelled';
  // NEVER when it must not fold (a popup, a menu, a flyout of a menu link, a region whose named trigger is hidden or
  // chrome); null when only the sibling rules may apply.
  const NEVER = '-';
  const labelledBy = h => {
    const id = String(h.getAttribute('aria-labelledby') || '').trim().split(/\s+/)[0];
    const t = id ? document.getElementById(id) : null;
    return t && rendered(t) && !triggerChrome(t) ? t : null;
  };
  const foldReason = h => {
    if (NO_FOLD_ROLES.has(roleOf(h))) { return NEVER; }
    if (h.id && triggerById.has(h.id)) {
      const t = triggerById.get(h.id);
      return rendered(t) && !triggerChrome(t) && !linkTrigger(t) ? { reason: 'aria', trigger: t } : NEVER;
    }
    if (roleOf(h) === 'tabpanel') { return { reason: 'tab', trigger: labelledBy(h) }; }
    if (h.getAttribute('hidden') === 'until-found') { return { reason: 'until-found', trigger: labelledBy(h) }; }
    const t = labelledBy(h);
    if (t && (t.hasAttribute('aria-expanded') || tagOf(t) === 'BUTTON' || /^(button|tab)$/.test(roleOf(t)))) {
      return { reason: 'labelled', trigger: t };
    }
    return null;
  };
  // The sibling rule: a hidden block right after its visible question or header bar. A submit button is no
  // question (what follows it is a message after sending), and the block must be the very next element: a second
  // hidden block after the first (another result of a calculator) has no trigger of its own.
  const submits = p => p.matches('button[type=submit],input[type=submit]')
    || !!p.querySelector('button[type=submit],input[type=submit]');
  const siblingTrigger = p => shownChars(p) > 0 && looksLikeTrigger(p) && !chromeContext(p) && !submits(p);
  const asksQuestion = p => QUESTION_END.test(String(p.innerText || '').trim());
  // Accordions repeat their pattern (the same kind of hidden block in the same kind of container); a lone hidden
  // block after a heading or button (a result, a message) folds only when its trigger asks a question.
  const firstClass = el => el ? tagOf(el) + '.' + (classOf(el).trim().split(/\s+/)[0] || '') : '';
  const signatureOf = el => firstClass(el) + '<' + firstClass(el.parentElement);
  // A read-more continuation: a hidden block between a paragraph and a short toggle after it ("Mehr lesen").
  const moreToggle = n => {
    if (!n || !rendered(n) || chromeContext(n)) { return false; }
    const kids = listOf(n.children);
    const toggle = n.matches('button,[role=button],[aria-expanded],a') ? n : (kids.length === 1 ? kids[0] : null);
    if (!toggle || !toggle.matches('button,[role=button],[aria-expanded],a') || linkTrigger(toggle) || submits(toggle)) {
      return false;
    }
    const words = lineOf(n).split(' ').filter(w => w).length;
    return words >= 1 && words <= 4;
  };
  // folds keyed by their trigger and text: the same answer under two questions stays with both
  const seenFolds = new Set();
  const acceptFold = (region, skip, label, min, linkCheck) => {
    if (chromeContext(region)) { return null; }
    const text = hiddenText(region, skip);
    const n = norm(text);
    const key = norm(label) + '|' + n;
    if (n.length < min || seenFolds.has(key)) { return null; }
    // a longer hidden text that the page shows anyway (a second layout of the same text) adds nothing
    if (n.length >= MIN_FOLD_CHARS && baseWords.includes(' ' + n + ' ')) { return null; }
    if (linkCheck && linkShare(region, norm(region.textContent).length) >= 0.6) { return null; }
    if (region.querySelector('input:not([type=hidden]),select,textarea') && n.length < 300) { return null; }
    seenFolds.add(key);
    return text;
  };
  // A trigger that is not right before its region (a tab of a tab list) names the fold: "Gewerbekunden" + panel. A
  // toggle after its region ("mehr" behind a sentence) names nothing. Composition leaves the name out again when the
  // text right before the fold already ends with it (a question in a header around the button).
  const withLabel = (region, trigger, text) => {
    if (!trigger || region.contains(trigger) || (region.compareDocumentPosition(trigger) & 4) !== 0) {
      return { text: text, answer: text };
    }
    const prev = previousElement(region);
    if (prev && (prev === trigger || prev.contains(trigger))) { return { text: text, answer: text }; }
    const label = lineOf(trigger);
    const words = label.split(' ').filter(w => w).length;
    if (words === 0 || words > 12 || (norm(text) + ' ').startsWith(norm(label) + ' ')) { return { text: text, answer: text }; }
    return { text: label + '\n' + text, answer: text, label: label };
  };
  const holdsMainContent = el => el.matches('main,article,[role=main],h1')
    || !!el.querySelector('main,article,[role=main],h1');
  const dropReason = el => {
    const reason = chromeReason(el);
    if (!reason || holdsMainContent(el)) { return null; }
    // never a large part of the page: a fixed wrapper around the whole page is no layer over it
    return shownChars(el) > 0.4 * baseNorm.length && reason !== 'navigation' && reason !== 'frame'
      && reason !== 'links' ? null : reason;
  };
  // Kept out of sight: an element taken out of the flow (positioned absolute or fixed, as skip links and labels for
  // screen readers are) whose own layout box is at most one pixel or is placed before the left or top edge of the
  // page. Layout offsets leave transforms out, so a slide that a carousel moved aside is no such place. Inside a
  // positioned box (a ticker places its cells by their left edge), only a link to a place on this page counts, when
  // it lies far before the box's edge (left: -9999px) or before the page's edge. The position is read first, which
  // spares every link in the flow.
  const outOfSight = (el, cs) => {
    if (!cs || (cs.position !== 'absolute' && cs.position !== 'fixed') || typeof el.offsetWidth !== 'number') {
      return false;
    }
    if (el.offsetWidth <= 1 && el.offsetHeight <= 1) { return true; }
    const box = el.offsetParent;
    const page = !box || box === body || box === document.documentElement;
    if (page && (el.offsetLeft + el.offsetWidth <= 0 || el.offsetTop + el.offsetHeight <= 0)) { return true; }
    // a skip link: a link to a place on this page, far before the edge of its box, or moved before the page's top
    // or left edge (by a transform, or a small offset inside a header); a carousel cell links to another page or "#"
    const href = tagOf(el) === 'A' ? String(el.getAttribute('href') || '') : '';
    if (href.length < 2 || href[0] !== '#' || !document.getElementById(decodeURIComponentSafe(href.slice(1)))) {
      return false;
    }
    if (el.offsetLeft + el.offsetWidth <= -1000 || el.offsetTop + el.offsetHeight <= -1000) { return true; }
    const r = el.getBoundingClientRect();
    return r.bottom + window.scrollY <= 0 || r.right + window.scrollX <= 0;
  };
  const decodeURIComponentSafe = s => { try { return decodeURIComponent(s); } catch (e) { return s; } };
  const chromeReason = el => {
    const tag = tagOf(el);
    const role = roleOf(el);
    const cs = styleOf(el);
    // a link or a section heading no reader of the page sees ("Zum Inhalt springen", "Service" over a menu)
    if ((tag === 'A' || /^H[2-6]$/.test(tag)) && outOfSight(el, cs) && norm(el.textContent).length > 0) {
      return 'unseen';
    }
    const modal = tag === 'DIALOG' || role === 'dialog' || role === 'alertdialog'
      || el.getAttribute('aria-modal') === 'true';
    const layer = modal || (cs && (cs.position === 'fixed' || cs.position === 'sticky'));
    const menu = tag === 'NAV' || role === 'navigation' || role === 'menu' || role === 'menubar';
    const frame = (tag === 'HEADER' || tag === 'FOOTER' || role === 'banner' || role === 'contentinfo')
      && pageLevelFrame(el);
    // the text of an element is measured only where a rule may apply (a wrapper may hold megabytes of script data)
    if (!layer && !menu && !frame && tag !== 'UL' && tag !== 'OL') { return null; }
    const total = norm(el.textContent).length;
    if (total === 0) { return null; }
    if (layer) {
      const shown = shownChars(el);
      if (shown > 0 && shown < 4000) {
        const said = String(el.innerText || '');
        // a consent layer: marked as one by id or class, or a short box that asks to accept cookies
        if (consentish(el) && (/cookie/i.test(said) || CONSENT_WORDS.test(said))) { return 'consent'; }
        if (shown < 1500 && /cookie/i.test(said) && CONSENT_WORDS.test(said)
          && el.querySelector('button,[role=button],input[type=submit],input[type=button]')) { return 'consent'; }
        // a dialog open over the page on load is a popup (newsletter, offer, sign-in), never the article
        if (modal) { return 'dialog'; }
      }
    }
    if (menu) {
      // a tab list in a <nav> holds the labels of tab panels, which are page content
      if (el.matches(TAB_LIST) || el.querySelector(TAB_LIST)) { return null; }
      return linkShare(el, total) >= 0.5 ? 'navigation' : null;
    }
    if (frame && !insideMainContent(el)) {
      // a whole header or footer only when it holds next to nothing but links (a copyright line); one with an
      // address, opening hours or a contact box is read further, so only its link lists and menus are left out
      return linkShare(el, total) >= 0.6 && total - linkChars(el) <= 80 ? 'frame' : null;
    }
    if (tag === 'UL' || tag === 'OL') {
      // a pure link list outside the main content: short link entries only. In the main content a list of links
      // is often what the page says (documents to bring, offices, reports), and a list after a lead-in ending in a
      // colon belongs to it. A list of linked cards or teasers that hold a sentence is content.
      if (insideMainContent(el) || el.matches(TAB_LIST) || el.querySelector(TAB_LIST)) { return null; }
      const lead = previousElement(el);
      if (lead && /:\s*$/.test(String(lead.innerText || '').trim())) { return null; }
      let items = 0;
      for (const li of el.children) {
        if (tagOf(li) !== 'LI') { continue; }
        const said = String(li.textContent || '').replace(/\s+/g, ' ').trim();
        const own = norm(said).length;
        if (own === 0) { continue; }
        if (linkChars(li) < own * 0.9) { return null; }
        if (own > 160 || li.querySelector('p,h1,h2,h3,h4,h5,h6,blockquote,figcaption,dl,table')) { return null; }
        if (said.split(' ').length > 6 || /[.!…](\s|$)/.test(said)) { return null; }
        items++;
      }
      return items >= 3 ? 'links' : null;
    }
    return null;
  };

  const units = new Map();
  const loose = [];
  // One pass over the children: the last element sibling and whether it was rendered are carried along, so a hidden
  // block finds its trigger without walking back (long hidden lists stay linear).
  const scan = el => {
    let before = null;
    let beforeShown = false;
    for (const c of el.children) {
      if (units.size >= MAX_FOLDS) { return; }
      const tag = tagOf(c);
      if (SKIP.has(tag) || !displayedOrHidden(c)) { continue; }
      const shown = shownHere(c);
      const trigger = beforeShown ? before : null;
      before = c;
      beforeShown = shown;
      if (CONTROL.has(tag)) { continue; }
      if (!shown) {
        if (tagOf(el) === 'DETAILS') { continue; }
        const why = foldReason(c);
        if (why === NEVER) { continue; }
        if (why) {
          const label = why.trigger ? lineOf(why.trigger) : '';
          const text = acceptFold(c, null, label, MIN_ANSWER_CHARS, why.reason === 'until-found');
          if (text !== null) {
            const named = withLabel(c, why.trigger, text);
            units.set(c, { kind: 'fold', text: named.text, answer: named.answer, label: named.label,
              reason: why.reason, trigger: why.trigger });
          }
          continue;
        }
        loose.push({ el: c, trigger: trigger });
        continue;
      }
      if (tag === 'DETAILS' && !c.open) {
        const summary = listOf(c.children).find(k => tagOf(k) === 'SUMMARY') || null;
        const question = summary ? String(summary.innerText || '').trim() : '';
        const answer = acceptFold(c, summary, question, MIN_ANSWER_CHARS, false);
        if (answer !== null) {
          units.set(c, { kind: 'details', text: question ? question + '\n' + answer : answer, answer: answer,
            reason: 'details' });
          continue;
        }
      }
      const drop = dropReason(c);
      if (drop) { units.set(c, { kind: 'drop', reason: drop }); continue; }
      scan(c);
    }
  };
  scan(body);
  const siblings = loose.filter(s => s.trigger && siblingTrigger(s.trigger));
  const signatures = new Map();
  for (const s of siblings) { signatures.set(signatureOf(s.el), (signatures.get(signatureOf(s.el)) || 0) + 1); }
  for (const s of loose) {
    if (units.size >= MAX_FOLDS) { break; }
    if (s.trigger && siblingTrigger(s.trigger)) {
      const question = asksQuestion(s.trigger);
      if (signatures.get(signatureOf(s.el)) < 2 && !question) { continue; }
      const text = acceptFold(s.el, null, lineOf(s.trigger), question ? MIN_ANSWER_CHARS : MIN_FOLD_CHARS, true);
      if (text !== null) { units.set(s.el, { kind: 'fold', text: text, answer: text, reason: 'sibling', trigger: s.trigger }); }
      continue;
    }
    if (s.trigger && tagOf(s.trigger) === 'P' && shownChars(s.trigger) >= 40 && moreToggle(nextElement(s.el))) {
      const text = acceptFold(s.el, null, '', MIN_FOLD_CHARS, true);
      if (text !== null) { units.set(s.el, { kind: 'fold', text: text, answer: text, reason: 'more' }); }
    }
  }
  // A hidden copy of an accordion (the mobile layout) is one fold that repeats the answers folded one by one at the
  // visible copy: a fold whose every line stands as a line in the page or in a shorter fold is left out. Lines are
  // compared whole, so a short answer ("Reisepass", "22,80 Euro") is never taken for a word somewhere on the page.
  const baseLines = new Set(base.split('\n').map(norm).filter(l => l));
  const entries = listOf(units.entries()).filter(e => e[1].kind !== 'drop').map(e => ({ el: e[0],
    length: norm(e[1].answer).length, lines: e[1].answer.split('\n').map(norm).filter(l => l) }));
  entries.sort((a, b) => a.length - b.length);
  const shorterLines = new Set();
  let sameLength = [], length = -1;
  for (const e of entries) {
    if (e.length !== length) { sameLength.forEach(l => shorterLines.add(l)); sameLength = []; length = e.length; }
    if (e.lines.some(l => l.length >= MIN_FOLD_CHARS)
      && e.lines.every(l => baseLines.has(l) || shorterLines.has(l))) {
      units.delete(e.el);
      continue;
    }
    sameLength = sameLength.concat(e.lines);
  }
  // The name of a left-out list: a short line right before a left-out link list or menu, with nothing after it in
  // its box but left-out parts ("Rechtliches" over the legal links of a footer), names a list that is no longer
  // there. Lists are taken from the last, so the names of several lists in one box go together.
  // A name is a block of its own (no part of running text) and looks like a title: a section heading, or words that
  // all start with a capital or are signs ("Rechtliches", "Informationen & Hilfe"), without a digit, an @ or the
  // end of a sentence. A short fact ("Di–So 10–17 Uhr", "Bescheinigung gilt unbegrenzt") is no name. A block that
  // holds a folded answer or anything else the rules found is no name either.
  const blank = n => SKIP.has(tagOf(n)) || norm(n.textContent).length === 0;
  const holdsUnit = p => {
    for (const [el, u] of units) { if (p.contains(el) || (u.trigger && p.contains(u.trigger))) { return true; } }
    return false;
  };
  const namesList = p => {
    if (holdsMainContent(p) || inlineish(p) || p.querySelector('input,select,textarea') || !shownHere(p)) {
      return false;
    }
    for (const t of p.parentElement ? p.parentElement.childNodes : []) {
      if (t.nodeType === 3 && t.data.trim()) { return false; }
    }
    const text = String(p.innerText || '').trim();
    const words = text.split(/\s+/).filter(w => w);
    if (words.length < 1 || words.length > 6 || text.length > 60 || text.includes('\n') || /[.!?…](\s|$)|\d|@/.test(text)) {
      return false;
    }
    if (holdsUnit(p)) { return false; }
    if (/^H[2-6]$/.test(tagOf(p)) || roleOf(p) === 'heading') { return true; }
    // any other block names a list only as the first thing in its box (after the box's own heading, "Ausgebucht" or
    // "Kostenlos" is a fact about it), with every word capitalised in the page's own text (not by CSS)
    for (let n = p.previousElementSibling; n; n = n.previousElementSibling) {
      const u = units.get(n);
      if (!blank(n) && !(u && u.kind === 'drop')) { return false; }
    }
    return String(p.textContent || '').trim().split(/\s+/).filter(w => w)
      .every(w => /^[\p{Lu}]/u.test(w) || !/\p{L}/u.test(w));
  };
  // after the name in its box: left-out parts only (empty boxes and scripts aside; a hidden answer is no such part)
  const restLeftOut = p => {
    for (let n = p.nextElementSibling; n; n = n.nextElementSibling) {
      if (blank(n)) { continue; }
      const u = units.get(n);
      if (!u || u.kind !== 'drop') { return false; }
    }
    return true;
  };
  const leftOutLists = listOf(units.entries()).filter(e => e[1].kind === 'drop'
    && (e[1].reason === 'links' || e[1].reason === 'navigation')).map(e => e[0]);
  for (let k = leftOutLists.length - 1; k >= 0; k--) {
    let p = leftOutLists[k].previousElementSibling;
    while (p && blank(p)) { p = p.previousElementSibling; }
    if (p && !units.has(p) && namesList(p) && restLeftOut(p)) { units.set(p, { kind: 'drop', reason: 'label' }); }
  }
  // When the left-out parts would be most of the page, the page is no page with chrome around it: keep it whole.
  let dropTotal = 0;
  for (const [el, u] of units) { if (u.kind === 'drop') { dropTotal += shownChars(el); } }
  if (dropTotal > 0.6 * baseNorm.length) {
    for (const [el, u] of listOf(units.entries())) { if (u.kind === 'drop') { units.delete(el); } }
  }

  let folds = 0, foldChars = 0, drops = 0, dropChars = 0;
  const reasons = {};
  for (const [el, u] of units) {
    reasons[u.reason] = (reasons[u.reason] || 0) + 1;
    if (u.kind === 'drop') { drops++; dropChars += String(el.innerText || '').length; }
    else { folds++; foldChars += u.text.length + 2; } // the text and the breaks around it
  }
  // schema.org FAQ data (JSON-LD, also when a script put it in later): question and answer pairs whose answer the
  // page shows nowhere, because the page renders an answer only while it is open. Added after the page text.
  const faqData = () => {
    const pairs = [];
    // answer HTML as text with its paragraphs, list items and line breaks as lines (textContent glues them)
    const plain = html => {
      const s = String(html || '');
      if (!/[<&]/.test(s)) { return s.replace(/\s+/g, ' ').trim(); }
      try { return hiddenText(new DOMParser().parseFromString(s, 'text/html').body, null); }
      catch (e) { return s.replace(/\s+/g, ' ').trim(); }
    };
    const visit = (node, depth) => {
      if (!node || typeof node !== 'object' || depth > 6 || pairs.length >= MAX_FOLDS) { return; }
      if (Array.isArray(node)) { node.forEach(n => visit(n, depth + 1)); return; }
      const type = [].concat(node['@type'] || []).map(String);
      if (type.includes('Question')) {
        const answer = [].concat(node.acceptedAnswer || node.suggestedAnswer || [])[0];
        const q = plain(node.name).replace(/\s+/g, ' ').trim();
        const a = answer ? plain(answer.text) : '';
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
  // FAQ data the text does not hold yet. A question the page shows as a line of its own (an accordion that renders
  // its answer only while it is open) gets its answer right after it, behind the sign of its toggle on the next line
  // ("+"), when the place is sure: the data asks that question once, and the page shows it on one line, or on one
  // line followed by the sign of a toggle (an accordion below a list of its questions). A question asked twice (two
  // sections that ask the same) or shown nowhere goes after the page text with its answer, as one paragraph: the
  // order of the data need not be the order of the page. An answer is in the text when it stands there word for
  // word apart from spaces, starting and ending at word edges (FAQ data often glues list items: "Solarmodule" + "Es
  // kommt"), with digits kept apart ("1,5" is no "15"); a short answer is checked together with its question.
  const mergeFaqData = text => {
    const pairs = faqData();
    if (pairs.length === 0) { return { text: text, count: 0, chars: 0 }; }
    const squash = s => norm(s).replace(/(?<!\d) | (?!\d)/g, '');
    const words = ' ' + norm(text) + ' ';
    // the page text without spaces, and where its words start and end in it
    const nt = norm(text);
    let squashed = '';
    const edges = new Set([0]);
    for (let i = 0; i < nt.length; i++) {
      const c = nt[i];
      if (c === ' ') {
        edges.add(squashed.length);
        if (/\d/.test(nt[i - 1] || '') && /\d/.test(nt[i + 1] || '')) { squashed += ' '; edges.add(squashed.length); }
        continue;
      }
      squashed += c;
    }
    edges.add(squashed.length);
    const shown = (q, a) => {
      const n = norm(a);
      // a short answer is checked with its question, a longer one alone
      if (words.includes(' ' + (n.length < MIN_FOLD_CHARS ? norm(q) + ' ' + n : n) + ' ')) { return true; }
      const sa = squash(n.length < MIN_FOLD_CHARS ? q + ' ' + a : a);
      for (let at = squashed.indexOf(sa); at >= 0; at = squashed.indexOf(sa, at + 1)) {
        if (edges.has(at) && edges.has(at + sa.length)) { return true; }
      }
      return false;
    };
    const lines = text.split('\n');
    const keys = lines.map(norm);
    const added = new Set();
    const asked = new Map();
    const open = [];
    for (const [q, a] of pairs) {
      const key = norm(q) + '|' + norm(a);
      if (norm(a).length < MIN_ANSWER_CHARS || added.has(key)) { continue; }
      added.add(key);
      asked.set(norm(q), (asked.get(norm(q)) || 0) + 1);
      if (!shown(q, a)) { open.push([q, a]); }
    }
    if (open.length === 0) { return { text: text, count: 0, chars: 0 }; }
    const where = new Map();
    keys.forEach((k, i) => { if (asked.has(k)) { if (!where.has(k)) { where.set(k, []); } where.get(k).push(i); } });
    const toggled = i => i + 1 < lines.length && keys[i + 1] === '' && lines[i + 1].trim() !== '';
    const questionLines = new Set();
    const answersAfter = new Map();
    const extra = [];
    let chars = 0;
    for (const [q, a] of open) {
      const nq = norm(q);
      let at = where.get(nq) || [];
      // more lines than one: the line with the sign of a toggle after it (the accordion, not a list of the questions)
      if (at.length > 1) { at = at.filter(toggled); }
      if (nq === '' || asked.get(nq) !== 1 || at.length !== 1) {
        extra.push(q + '\n' + a);
        chars += q.length + a.length + 3;
        continue;
      }
      const i = at[0];
      questionLines.add(i);
      const end = toggled(i) ? i + 1 : i;
      if (!answersAfter.has(end)) { answersAfter.set(end, []); }
      answersAfter.get(end).push(a);
      chars += a.length + 2;
    }
    const count = open.length;
    if (count === 0) { return { text: text, count: 0, chars: 0 }; }
    // the question with its answer is a paragraph of its own
    const out = [];
    for (let i = 0; i < lines.length; i++) {
      if (questionLines.has(i) && out.length > 0 && out[out.length - 1].trim() !== '') { out.push(''); }
      out.push(lines[i]);
      const answers = answersAfter.get(i);
      if (answers) {
        out.push(answers.join('\n'));
        if (i + 1 < lines.length && lines[i + 1].trim() !== '') { out.push(''); }
      }
    }
    let merged = out.join('\n');
    if (extra.length > 0) { merged = merged.replace(/\s+$/, '') + '\n\n' + extra.join('\n\n'); }
    return { text: merged, count: count, chars: chars };
  };

  if (units.size === 0) {
    const merged = mergeFaqData(base);
    if (merged.count === 0) {
      return { text: base, folds: 0, foldChars: 0, drops: 0, dropChars: 0, reasons: '' };
    }
    return { text: merged.text, folds: merged.count, foldChars: merged.chars, drops: 0, dropChars: 0,
      reasons: 'faq-data:' + merged.count };
  }

  // A fold whose hidden element sits inside a sentence, a heading or a table row goes after that block, so the
  // sentence or the row stays whole: the block it goes after is the outermost inline host, or the table around a
  // row (the innermost one). A hidden block in a cell that holds blocks (an accordion panel in a page laid out in a
  // table) is no part of a row and stays after its trigger; a hidden phrase inside a list item or a box of text
  // ("Sie brauchen eine <span hidden>...</span> und ...") goes after that item.
  const textAround = hidden => {
    const parent = hidden.parentElement;
    let text = false;
    for (const s of parent.childNodes) {
      if (s.nodeType === 3 && s.data.trim()) { text = true; }
      if (s.nodeType === 1 && s !== hidden && displayed(s) && !inlineish(s) && !SKIP.has(tagOf(s))) { return false; }
    }
    return text;
  };
  // a cell of a data table holds a short line (a word, a button), a cell of a page laid out in a table holds blocks
  const dataCell = cell => {
    for (const c of cell.children) {
      if (displayed(c) && !inlineish(c) && !SKIP.has(tagOf(c))) { return false; }
    }
    return true;
  };
  const anchorOf = hidden => {
    const parent = hidden.parentElement;
    if (!parent || parent === body) { return null; }
    const phrasing = PHRASING.has(tagOf(hidden));
    const cell = tagOf(parent) === 'TD' || tagOf(parent) === 'TH';
    const host = inlineish(parent) || (INLINE_HOST.has(tagOf(parent)) && (phrasing || !cell || dataCell(parent)))
      || (phrasing && textAround(hidden));
    if (!host) { return null; }
    let e = parent;
    while (e.parentElement && e.parentElement !== body && tagOf(e) !== 'TABLE') {
      const up = e.parentElement;
      if (inlineish(e) || TABLE_PART.has(tagOf(e)) || inlineish(up) || INLINE_HOST.has(tagOf(up))
        || TABLE_PART.has(tagOf(up))) {
        e = up;
        continue;
      }
      break;
    }
    return e;
  };
  const after = new Map();
  for (const [el, u] of units) {
    if (u.kind !== 'fold') { continue; }
    const at = anchorOf(el);
    if (at) {
      u.at = at;
      if (!after.has(at)) { after.set(at, []); }
      after.get(at).push(u);
    }
  }
  // Compose: the ancestors of the changed places are walked, every other element contributes its own innerText.
  const ancestors = new Set();
  for (const [el, u] of units) {
    for (let p = (u.at || el).parentElement; p && p !== body; p = p.parentElement) { ancestors.add(p); }
  }
  const breaksOf = el => {
    if (el.tagName === 'P') { return 2; }
    const cs = styleOf(el);
    const d = cs ? cs.display : 'block';
    if (d.startsWith('inline') || d === 'contents' || d.startsWith('ruby')) { return 0; }
    if (d === 'table-cell') { return -1; }
    return 1;
  };
  // innerText sets a paragraph apart by a blank line; a block that starts or ends with a paragraph keeps it
  const edgeParagraph = (el, first) => {
    let e = el;
    for (let depth = 0; e && depth < 8; depth++) {
      if (tagOf(e) === 'P') { return true; }
      e = first ? e.firstElementChild : e.lastElementChild;
    }
    return false;
  };
  // An inline element (a custom element, a link card, display:contents) that starts or ends with a block: innerText
  // sets that block apart, so the element's text is set apart the same way
  const edgeBlock = (el, first) => {
    let n = first ? el.firstChild : el.lastChild;
    for (let depth = 0; n && depth < 12; depth++) {
      if (n.nodeType === 3) {
        if (n.data.trim()) { return 0; }
      } else if (n.nodeType === 1 && !SKIP.has(tagOf(n))) {
        const cs = styleOf(n);
        const d = cs ? String(cs.display || '') : 'inline';
        if (d !== 'none') {
          if (d === 'contents' || d.startsWith('inline')) {
            if (d === 'contents' || d === 'inline') { n = first ? n.firstChild : n.lastChild; continue; }
            return 0;
          }
          return tagOf(n) === 'P' || edgeParagraph(n, first) ? 2 : 1;
        }
      }
      n = first ? n.nextSibling : n.previousSibling;
    }
    return 0;
  };
  // text of an inline SVG (its <text> elements) or MathML, which innerText shows and which has no innerText itself
  const drawnText = el => (tagOf(el) === 'SVG' ? listOf(el.querySelectorAll('text')).map(t => t.textContent)
    : [el.textContent]).map(t => String(t || '').replace(/\s+/g, ' ').trim()).filter(t => t).join(' ');
  const tightBefore = el => {
    if (['LI', 'DD', 'DT', 'TD', 'TH'].includes(tagOf(el.parentElement))) { return true; }
    for (let s = el.previousSibling; s; s = s.previousSibling) {
      if (s.nodeType === 3) { if (s.data.trim()) { return true; } continue; }
      if (s.nodeType === 1) { return inlineish(s); }
    }
    return false;
  };
  const items = [];
  const walk = el => {
    const cs = styleOf(el);
    const visible = !cs || cs.visibility === 'visible';
    const space = cs ? String(cs.whiteSpace || 'normal') : 'normal';
    const keepsLines = /^(pre|break-spaces)/.test(space);
    for (const n of el.childNodes) {
      if (n.nodeType === 3) {
        if (!visible) { continue; }
        if (!keepsLines) { items.push(n.data.replace(/\s+/g, ' ')); continue; }
        // pre, pre-wrap, pre-line: the line breaks (and in pre, the indentation) of the text are the page's own
        for (const part of n.data.split(/(\n+)/)) {
          if (part === '') { continue; }
          if (part[0] === '\n') { items.push({ lines: Math.min(2, part.length) }); continue; }
          items.push({ pre: space === 'pre-line' ? part.replace(/[ \t\f\r]+/g, ' ') : part });
        }
        continue;
      }
      if (n.nodeType !== 1) { continue; }
      const tag = tagOf(n);
      if (tag === 'BR') { items.push({ lines: 1 }); continue; }
      if (SKIP.has(tag)) {
        if ((tag === 'SVG' || tag === 'MATH') && n.getAttribute('aria-hidden') !== 'true' && shownHere(n)) {
          const drawn = drawnText(n);
          if (drawn) { items.push(drawn); }
        }
        continue;
      }
      const u = units.get(n);
      if (u) {
        if (u.at) { continue; }
        // a left-out part ends the line; a link or heading out of sight leaves the sentence around it whole, except
        // between the items of a flex or grid box, which stand apart
        if (u.kind === 'drop') {
          if (u.reason !== 'unseen') { items.push(Math.max(1, breaksOf(n))); continue; }
          const box = styleOf(el);
          if (box && /flex|grid/.test(String(box.display || ''))) { items.push(1); }
          continue;
        }
        if (u.kind === 'fold') { items.push({ force: 1 }); items.push({ fold: u }); items.push(2); continue; }
        // a closed details: its summary stays on the line after the text before it in a list item or a cell
        items.push(tightBefore(n) ? 1 : 2); items.push(u.text); items.push(2);
        continue;
      }
      const b = breaksOf(n);
      if (ancestors.has(n)) {
        items.push(Math.max(0, b)); walk(n); items.push(b === -1 ? '\t' : Math.max(0, b));
      } else if (displayed(n)) {
        // the element's own innerText leaves out whatever of it is hidden and keeps a shown child of a hidden box
        const t = String(n.innerText || '').replace(/^\n+|\n+$/g, '');
        if (b === -1) { items.push(t); items.push('\t'); }
        else if (b === 0) { items.push(edgeBlock(n, true)); items.push(t); items.push(edgeBlock(n, false)); }
        else { items.push(edgeParagraph(n, true) ? 2 : b); items.push(t); items.push(edgeParagraph(n, false) ? 2 : b); }
      }
      const later = after.get(n);
      if (later) {
        for (const fold of later) { items.push({ force: 1 }); items.push({ fold: fold }); items.push(2); }
      }
    }
  };
  walk(body);
  let out = '';
  let pending = 0, force = -1, started = false;
  for (const it of items) {
    if (typeof it === 'number') { pending = Math.max(pending, it); continue; }
    let s = it;
    let pre = false;
    if (typeof it === 'object' && it.fold) {
      // a named fold whose name is already the line before it ("4.1 Was kostet die Prüfung?" in the header around
      // its button): the answer alone. The line must end with the whole name and hold at most two words more (a
      // section number "4.1.2" is no word), so a sentence that merely ends with the same word ("... im Jahr") keeps
      // the name of the tab "Jahr".
      const u = it.fold;
      const last = norm(out.slice(out.lastIndexOf('\n') + 1));
      const name = norm(u.label);
      const lettered = t => t.split(' ').filter(w => /\p{L}/u.test(w)).length;
      const named = name !== '' && (' ' + last).endsWith(' ' + name) && lettered(last) - lettered(name) <= 2;
      s = named ? u.answer : u.text;
      // a fold that starts with the line right before it (its button, then the question again as the heading of
      // the answer): that line once
      const cut = s.indexOf('\n');
      if (cut > 0 && last !== '' && norm(s.slice(0, cut)) === last) { s = s.slice(cut).replace(/^\n+/, ''); }
    } else if (typeof it === 'object') {
      if (it.pre === undefined) {
        if (it.lines) { pending = started ? Math.min(2, pending + it.lines) : 0; } else { force = it.force; }
        continue;
      }
      s = it.pre;
      pre = true;
    }
    if (s === '') { continue; }
    if (!pre && s.trim() === '' && s !== '\t') {
      if (started && pending === 0 && force < 0) { out += ' '; }
      continue;
    }
    const k = started ? (force >= 0 ? force : pending) : 0;
    if (k > 0) { out += '\n'.repeat(k); }
    if (!pre) {
      // a joined text starts its line without the spaces of the join, and two joins leave one space
      if (k > 0 || !started) { s = s.replace(/^[ \t]+/, ''); }
      else if (out.endsWith(' ')) { s = s.replace(/^ +/, ''); }
    }
    out += s;
    started = true; pending = 0; force = -1;
  }
  out = out.replace(/[ \t]+\n/g, '\n').replace(/\n{3,}/g, '\n\n').trim();
  if (norm(out).length < 0.3 * baseNorm.length) {
    // the composed text lost most of the page, which no rule here means to do: read the page as before
    return { text: base, folds: 0, foldChars: 0, drops: 0, dropChars: 0, reasons: '' };
  }
  const merged = mergeFaqData(out);
  if (merged.count > 0) {
    out = merged.text;
    folds += merged.count;
    foldChars += merged.chars;
    reasons['faq-data'] = merged.count;
  }
  const reasonLine = Object.keys(reasons).sort().map(k => k + ':' + reasons[k]).join(',');
  return { text: out, folds: folds, foldChars: foldChars, drops: drops, dropChars: dropChars, reasons: reasonLine };
}
