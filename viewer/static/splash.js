// The Efira app's launch animation as a splash over the page.
(() => {
  // The page loaded again by its own script (the viewer's log closed or changed: efira-quiet, set under 10 s before): no
  // splash, the page fades in out of the paper it had faded to.
  let quiet = -1;
  try {
    const at = sessionStorage.getItem('efira-quiet');
    if (at) quiet = Date.now() - Number(at);
    sessionStorage.removeItem('efira-quiet');
  } catch (e) { /* no storage: the splash as always */ }
  if (matchMedia('(prefers-reduced-motion: reduce)').matches) return;
  const root = document.documentElement;
  if (quiet >= 0 && quiet < 10000) {
    const fade = document.createElement('style');
    fade.textContent = '@keyframes efira-quiet-in { from { opacity: 0; } } body { animation: efira-quiet-in .26s ease-out backwards; }';
    document.head.appendChild(fade);
    return;
  }
  const M = {"draw":530.0,"moveAt":510.0,"move":440.0,"lettersAt":730.0,"step":51.0,"letter":440.0,"maxStep":34.0,"s0":46.70272,"s1":29.1892,"mid0":[3533.95,784.5],"mid1":[953.76,944.96],"tf":"translate(-505.7 -514.5) scale(29.1892)","rise":188.5,"blur":168.8,"ease":{"draw":[0.45,0.0,0.25,1.0],"move":[0.4,0.0,0.2,1.0],"letter":[0.2,0.0,0.0,1.0],"fade":[0.3,0.0,0.4,1.0],"exit":[0.2,0.0,0.0,1.0],"out":[0.4,0.0,0.2,1.0]},"intro":1530.0,"exit":390.0,"grow":0.08,"page":1.06,"word":{"at":1040,"ms":1200,"shift":0.6,"hold":110}};
  // The page's word after the logo, if its tag names one (data-word), else none.
  const named = {"viewer": "<svg class=\"efira-splash-word\" viewBox=\"0 -720 3171 735\" preserveAspectRatio=\"xMinYMid meet\" style=\"--advance: 3.1710\" aria-hidden=\"true\"><path d=\"M307.2 0 -0.9 -705H87.3L362.4 -66.3H330L604.2 -705H689.5L381.4 0ZM755 -607.3V-698H854.7V-607.3ZM764.6 0V-486.3H845.6V0ZM1216.4 8.9Q1139.2 8.9 1083.5 -21.5Q1027.7 -52 997.3 -108.2Q967 -164.4 967 -241.9Q967 -317.9 996.9 -374.6Q1026.8 -431.3 1079.6 -463.3Q1132.5 -495.3 1200.8 -495.3Q1267.1 -495.3 1313.9 -466.3Q1360.7 -437.4 1386.1 -384.3Q1411.5 -331.1 1411.5 -256.7V-225.5H1028.7V-279H1358.5L1342 -265.6Q1342 -345.8 1306.7 -390.5Q1271.4 -435.2 1202.6 -435.2Q1152.2 -435.2 1116.8 -411.5Q1081.5 -387.7 1063.3 -346.1Q1045.2 -304.5 1045.2 -249.7V-243.8Q1045.2 -182.9 1064.8 -141.1Q1084.5 -99.3 1123 -77.8Q1161.5 -56.4 1216.3 -56.4Q1259.4 -56.4 1299.6 -69.9Q1339.8 -83.5 1376.5 -114.2L1403.5 -56.7Q1370.6 -26.7 1319.7 -8.9Q1268.9 8.9 1216.4 8.9ZM1652.3 0 1471.5 -486.3H1556L1705.3 -60.5H1680.7L1835.1 -486.3H1904L2055.4 -60.5H2031.8L2183.1 -486.3H2263.8L2082.4 0H2005.3L1846.1 -436.6H1889.3L1730 0ZM2576.4 8.9Q2499.2 8.9 2443.5 -21.5Q2387.7 -52 2357.3 -108.2Q2327 -164.4 2327 -241.9Q2327 -317.9 2356.9 -374.6Q2386.8 -431.3 2439.6 -463.3Q2492.5 -495.3 2560.8 -495.3Q2627.1 -495.3 2673.9 -466.3Q2720.7 -437.4 2746.1 -384.3Q2771.5 -331.1 2771.5 -256.7V-225.5H2388.7V-279H2718.5L2702 -265.6Q2702 -345.8 2666.7 -390.5Q2631.4 -435.2 2562.6 -435.2Q2512.2 -435.2 2476.8 -411.5Q2441.5 -387.7 2423.3 -346.1Q2405.2 -304.5 2405.2 -249.7V-243.8Q2405.2 -182.9 2424.8 -141.1Q2444.5 -99.3 2483 -77.8Q2521.5 -56.4 2576.3 -56.4Q2619.4 -56.4 2659.6 -69.9Q2699.8 -83.5 2736.5 -114.2L2763.5 -56.7Q2730.6 -26.7 2679.7 -8.9Q2628.9 8.9 2576.4 8.9ZM2888.6 0V-486.3H2967.7V-371H2957.7Q2974.8 -430.5 3016.9 -460.9Q3059 -491.3 3128 -496.3L3157 -498.8L3163.4 -428.9L3111.6 -423.5Q3043.7 -416.9 3007.1 -379.3Q2970.5 -341.7 2970.5 -277.3V0Z\"/></svg>"}[document.currentScript && document.currentScript.dataset.word] || '';
  // cubic-bezier(x1, y1, x2, y2), as Compose's CubicBezierEasing.
  const curve = ([x1, y1, x2, y2]) => {
    const at = (t, a, b) => ((1 + 3 * a - 3 * b) * t + 3 * b - 6 * a) * t * t + 3 * a * t;
    return x => {
      if (x <= 0) return 0;
      if (x >= 1) return 1;
      let lo = 0, hi = 1;
      for (let i = 0; i < 24; i++) { const t = (lo + hi) / 2; if (at(t, x1, x2) < x) lo = t; else hi = t; }
      return at((lo + hi) / 2, y1, y2);
    };
  };
  const ease = {};
  for (const k in M.ease) ease[k] = curve(M.ease[k]);
  const part = (t, from, span) => Math.min(Math.max((t - from) / span, 0), 1);
  const style = document.createElement('style');
  style.textContent = "html.efira-splash-cover::after { content: \"\"; position: fixed; inset: 0; z-index: 2147483646; background: #FAF9F5; }\n.efira-splash-box { position: fixed; inset: 0; z-index: 2147483647; display: grid; place-items: center; }\n.efira-splash-box > i { position: absolute; inset: 0; background: #FAF9F5; }\n.efira-splash-box > div { position: relative; width: min(56vw, 236px); }\n.efira-splash-box svg { display: block; width: 100%; height: auto; overflow: visible; }\n.efira-splash-box .mark { fill: #144E77; }\n.efira-splash-box .word { fill: #1F1E1D; }\n.efira-splash-box > div.efira-splash-with { --w: min(56vw, 236px); width: auto; display: flex; align-items: flex-start; }\n.efira-splash-box > .efira-splash-with > svg:first-child { flex: none; width: var(--w); }\n.efira-splash-box .efira-splash-word {\n  --s: calc(var(--w) * .1186); flex: none; width: calc(var(--s) * var(--advance)); height: calc(var(--s) * .735);\n  margin: calc(var(--w) * .13229 - var(--s) * .477) 0 0 calc(var(--w) * .058); fill: #6B6964; opacity: 0;\n}\n@media (max-width: 899px) {\n  .efira-splash-box > div.efira-splash-with { flex-direction: column; }\n  .efira-splash-box .efira-splash-word { --s: calc(var(--w) * .1186 * .85); margin: calc(var(--w) * .05) 0 0 calc(var(--w) * .394337); }\n}\n@media (prefers-color-scheme: dark) {\n  html.efira-splash-cover::after, .efira-splash-box > i { background: #1F1E1D; }\n  .efira-splash-box .mark { fill: #5197C6; }\n  .efira-splash-box .word { fill: #F3F1EA; }\n  .efira-splash-box .efira-splash-word { fill: #A8A59D; }\n}";
  document.head.appendChild(style);
  // The paper over the page from its first frame, until the logo's box is on it.
  root.classList.add('efira-splash', 'efira-splash-cover');

  const start = () => {
    let box, logo, mark, brush, letters = [], blurs, length, pxPerUnit, word, dx = 0, dy = 0, at = '';
    const show = t => {
      const stroke = ease.draw(part(t, 0, M.draw));
      const move = ease.move(part(t, M.moveAt, M.move));
      const s = M.s0 + (M.s1 - M.s0) * move;
      const x = M.mid0[0] + (M.mid1[0] - M.mid0[0]) * move, y = M.mid0[1] + (M.mid1[1] - M.mid0[1]) * move;
      mark.setAttribute('transform', `translate(${x - 50 * s} ${y - 50 * s}) scale(${s})`);
      if (stroke < 1) {
        brush.setAttribute('stroke-dasharray', `${length * stroke} ${length}`);
        mark.setAttribute('mask', 'url(#efira-splash-brush)');
      } else mark.removeAttribute('mask');
      letters.forEach((letter, i) => {
        const p = ease.letter(part(t, M.lettersAt + i * M.step, M.letter));
        letter.setAttribute('opacity', ease.fade(p));
        letter.setAttribute('transform', `translate(0 ${M.rise * (1 - p)})`);
        const b = M.blur * (1 - p);
        if (p > 0 && b * pxPerUnit > 0.3) {
          blurs[i].setAttribute('stdDeviation', b);
          letter.setAttribute('filter', `url(#efira-splash-blur${i})`);
        } else letter.removeAttribute('filter');
      });
      // The word: out of a blur, rising, on one gentle curve; the logo meanwhile from the middle to its place in the whole.
      if (word) {
        const p = ease.move(part(t, M.word.at, M.word.ms));
        const b = M.blur * pxPerUnit * (1 - p);
        word.style.opacity = p;
        word.style.transform = `translateY(${M.rise * pxPerUnit * (1 - p)}px)`;
        word.style.filter = p > 0 && b > 0.3 ? `blur(${b}px)` : 'none';
        const m = 1 - ease.move(part(t, M.word.at, M.word.ms * M.word.shift));
        at = `translate(${dx * m}px, ${dy * m}px) `;
        logo.style.transform = at;
      }
    };
    // On the way out: the logo grows a touch and fades with the paper.
    const leave = p => {
      const f = ease.out(p);
      box.firstChild.style.opacity = 1 - f;
      logo.style.opacity = 1 - f;
      logo.style.transform = `${at}scale(${1 + M.grow * ease.exit(p)})`;
    };
    const done = () => {
      if (box) box.remove();
      root.classList.remove('efira-splash', 'efira-splash-cover');
      style.remove();
    };
    // The way out as a view transition: a still picture of the splash grows a touch and fades over a live one of the
    // page coming down from M.page; the splash is gone from the page itself at once. False where there is none.
    const bezier = b => `cubic-bezier(${b.join(',')})`;
    const settle = () => {
      if (!document.startViewTransition) return false;
      const motion = document.createElement('style');
      motion.textContent = `
::view-transition-group(root), ::view-transition-group(efira-splash), ::view-transition-new(efira-splash) { animation: none; }
::view-transition-old(root) { animation: none; opacity: 0; }
::view-transition-new(root) { animation: efira-splash-page ${M.exit}ms ${bezier(M.ease.exit)} both; }
::view-transition-old(efira-splash) {
  animation: efira-splash-fade ${M.exit}ms ${bezier(M.ease.out)} both, efira-splash-grow ${M.exit}ms ${bezier(M.ease.exit)} both;
}
@keyframes efira-splash-page { from { transform: scale(${M.page}); } }
@keyframes efira-splash-fade { to { opacity: 0; } }
@keyframes efira-splash-grow { to { transform: scale(${1 + M.grow}); } }`;
      try {
        document.head.appendChild(motion);
        box.style.viewTransitionName = 'efira-splash';
        const shift = document.startViewTransition(done);
        shift.finished.finally(() => motion.remove());
        return true;
      } catch (e) {
        motion.remove();
        return false;
      }
    };
    const intro = named ? M.word.at + M.word.ms + M.word.hold : M.intro;
    let t = 0, last = null, outAt = -1, skip = false;
    const tick = now => {
      try {
        if (last !== null) t += Math.min(now - last, M.maxStep);
        last = now;
        if (outAt < 0 && (t >= intro || skip)) {
          outAt = t;
          if (settle()) return;
        }
        if (outAt < 0) show(t);
        else {
          const p = part(t, outAt, M.exit);
          leave(p);
          if (p >= 1) return done();
        }
        requestAnimationFrame(tick);
      } catch (e) { done(); }
    };
    try {
      box = document.createElement('div');
      box.className = 'efira-splash-box';
      box.setAttribute('aria-hidden', 'true');
      box.innerHTML = (named ? '<i></i><div class="efira-splash-with">' : '<i></i><div>') + "<svg viewBox=\"-204.1 -1 7476.1 1571\" role=\"img\" aria-label=\"Efira\"><defs><mask id=\"efira-splash-brush\" maskUnits=\"userSpaceOnUse\" x=\"0\" y=\"0\" width=\"100\" height=\"100\"><path d=\"M11.9956 66.9109L14.6258 61.5181C21.8285 46.7505 26.23 38.03 35.29 38.03C44.1 38.03 47.75 45.62 50 50C52.25 54.38 55.9 61.97 64.71 61.97C73.77 61.97 78.1715 53.2495 85.3742 38.4819L88.0044 33.0891\" fill=\"none\" stroke=\"#fff\" stroke-width=\"17\"/></mask><filter id=\"efira-splash-blur0\" x=\"-110%\" y=\"-55%\" width=\"320%\" height=\"210%\" color-interpolation-filters=\"sRGB\"><feGaussianBlur stdDeviation=\"0\"/></filter><filter id=\"efira-splash-blur1\" x=\"-110%\" y=\"-55%\" width=\"320%\" height=\"210%\" color-interpolation-filters=\"sRGB\"><feGaussianBlur stdDeviation=\"0\"/></filter><filter id=\"efira-splash-blur2\" x=\"-110%\" y=\"-55%\" width=\"320%\" height=\"210%\" color-interpolation-filters=\"sRGB\"><feGaussianBlur stdDeviation=\"0\"/></filter><filter id=\"efira-splash-blur3\" x=\"-110%\" y=\"-55%\" width=\"320%\" height=\"210%\" color-interpolation-filters=\"sRGB\"><feGaussianBlur stdDeviation=\"0\"/></filter><filter id=\"efira-splash-blur4\" x=\"-110%\" y=\"-55%\" width=\"320%\" height=\"210%\" color-interpolation-filters=\"sRGB\"><feGaussianBlur stdDeviation=\"0\"/></filter></defs><path class=\"mark\" transform=\"translate(-505.7 -514.5) scale(29.1892)\" d=\"M17.9 63.82C18.02 63.64 18.15 63.47 18.27 63.29C18.61 62.81 18.95 62.32 19.28 61.84C19.82 61.06 20.36 60.28 20.89 59.5C21.59 58.48 22.28 57.46 22.98 56.44C23.76 55.31 24.55 54.17 25.35 53.05C26.15 51.92 26.98 50.81 27.85 49.73C28.61 48.8 29.4 47.89 30.28 47.07C30.92 46.47 31.62 45.91 32.4 45.51C32.99 45.2 33.65 45 34.31 44.93C35.14 44.85 35.99 44.91 36.79 45.11C37.46 45.29 38.1 45.58 38.67 45.98C39.34 46.44 39.92 47.03 40.45 47.66C41.1 48.45 41.67 49.33 42.19 50.22C42.75 51.19 43.26 52.2 43.77 53.2C44.4 54.41 45.02 55.63 45.71 56.81C46.62 58.38 47.64 59.9 48.8 61.29C50.15 62.91 51.72 64.37 53.47 65.55C55.43 66.87 57.66 67.84 59.96 68.36C62.39 68.91 64.97 69 67.43 68.62C69.82 68.24 72.19 67.36 74.24 66.07C76.04 64.93 77.66 63.46 79.04 61.83C80.25 60.41 81.31 58.84 82.24 57.22C83.1 55.73 83.87 54.19 84.56 52.62C85.19 51.23 85.76 49.81 86.29 48.39C86.75 47.17 87.18 45.95 87.59 44.72C87.9 43.81 88.2 42.89 88.49 41.97C88.66 41.4 88.84 40.83 89.01 40.27C89.08 40.06 89.14 39.85 89.2 39.64A4 4 0 0 0 82.1 36.18C81.98 36.36 81.85 36.53 81.73 36.71C81.39 37.19 81.05 37.68 80.72 38.16C80.18 38.94 79.64 39.72 79.11 40.5C78.41 41.52 77.72 42.54 77.02 43.56C76.24 44.69 75.45 45.83 74.65 46.95C73.85 48.08 73.02 49.19 72.15 50.27C71.39 51.2 70.6 52.11 69.72 52.93C69.08 53.53 68.38 54.09 67.6 54.49C67.01 54.8 66.35 55 65.69 55.07C64.86 55.15 64.01 55.09 63.21 54.89C62.54 54.71 61.9 54.42 61.33 54.02C60.66 53.56 60.08 52.97 59.55 52.34C58.9 51.55 58.33 50.67 57.81 49.78C57.25 48.81 56.74 47.8 56.23 46.8C55.6 45.59 54.98 44.37 54.29 43.19C53.38 41.62 52.36 40.1 51.2 38.71C49.85 37.09 48.28 35.63 46.53 34.45C44.57 33.13 42.34 32.16 40.04 31.64C37.61 31.09 35.03 31 32.57 31.38C30.18 31.76 27.81 32.64 25.76 33.93C23.96 35.07 22.34 36.54 20.96 38.17C19.75 39.59 18.69 41.16 17.76 42.78C16.9 44.27 16.13 45.81 15.44 47.38C14.81 48.77 14.24 50.19 13.71 51.61C13.25 52.83 12.82 54.05 12.41 55.28C12.1 56.19 11.8 57.11 11.51 58.03C11.34 58.6 11.16 59.17 10.99 59.73C10.92 59.94 10.86 60.15 10.8 60.36A4 4 0 0 0 17.9 63.82Z\"/><g class=\"word\"><path d=\"M3640 602.2 3602 752.8 3640 902.2H3616L3500 794L3052 770V737L3500 709L3616 602.2Z M3956 477 3928 486 3711 107 3867 138H3013V70H3734L3871 9H3882Z M3737 1461 3988 1078 4017 1086 3906 1560H3893L3763 1500H3013V1432H3889Z M2744 1500V1469L2916 1426V143L2744 101V70H3182V1500Z\"/><path d=\"M4284 599 4245 617 4064 562V530L4258 466L4337 476H4790L4772 599Z M4469 1441 4620 1472V1500H4097V1472L4229 1441V498Q4229 390 4267 301Q4305 212 4373 148Q4441 84 4516.6 49Q4592.2 14 4678.8 14Q4727.9 14 4763.8 24Q4799.7 34 4823.1 52Q4846.5 70 4857.8 93.5Q4869.1 117 4869.1 145Q4869.1 185 4848 216Q4827 247 4795 247Q4787.2 247 4766.5 223Q4745.8 199 4716.2 167.5Q4686.6 136 4651.5 112Q4616.4 88 4578.9 88Q4541.5 88 4516.9 110.5Q4492.3 133 4480.6 178Q4468.9 223 4468.9 292Z\"/><path d=\"M5107 314Q5038 314 4998.5 268.5Q4959 223 4959 165Q4959 108 4998.5 66.5Q5038 25 5107 25Q5176 25 5213.5 66.5Q5251 108 5251 165Q5251 223 5213.5 268.5Q5176 314 5107 314Z M5239 445V645V1441L5368 1472V1500H4872V1472L5004 1441V668Q4993 659 4972.5 644Q4952 629 4925 609.5Q4898 590 4867 567V546L5230 445Z\"/><path d=\"M6121 457Q6169 457 6197 485Q6225 513 6225 561Q6225 620 6188 658Q6151 696 6095 696Q6067 696 6042 690Q6017 684 5990.5 678Q5964 672 5931 672Q5902 672 5876.5 681Q5851 690 5827.5 707Q5804 724 5778 748V703Q5856 619 5909.5 569.5Q5963 520 6000 496Q6037 472 6065 464.5Q6093 457 6121 457Z M5797 645V1441L5949 1472V1500H5431V1472L5562 1441V668Q5549 658 5531.5 645.5Q5514 633 5488.5 614Q5463 595 5426 567V546L5789 445H5797Z\"/><path d=\"M6884 839 6891 884Q6766 924 6689 961Q6612 998 6571.5 1035Q6531 1072 6516 1114Q6501 1156 6501 1207Q6501 1292 6545.5 1333Q6590 1374 6656 1374Q6706 1374 6743.5 1354Q6781 1334 6802.5 1295Q6824 1256 6824 1197V734Q6824 638 6775.5 587Q6727 536 6629 536Q6581 536 6535 542.5Q6489 549 6462 561L6512 515Q6507 562 6500 603.5Q6493 645 6484 675.5Q6475 706 6462 722Q6448 740 6419.5 750.5Q6391 761 6360 761Q6319 761 6296.5 745.5Q6274 730 6274 700Q6274 657 6315.5 613.5Q6357 570 6424.5 534Q6492 498 6572.5 476Q6653 454 6729 454Q6849 454 6921 489Q6993 524 7025.5 587Q7058 650 7058 735V1311Q7058 1342 7068 1360.5Q7078 1379 7096 1387.5Q7114 1396 7137 1396Q7168 1396 7198.5 1386.5Q7229 1377 7262 1356V1390Q7187 1473 7126.5 1497.5Q7066 1522 6998 1522Q6934 1522 6896 1495Q6858 1468 6841.5 1414.5Q6825 1361 6822 1284L6828 1287Q6810 1358 6771.5 1411Q6733 1464 6678.5 1492.5Q6624 1521 6558 1521Q6428 1521 6346.5 1453.5Q6265 1386 6265 1261Q6265 1196 6287 1146Q6309 1096 6373 1050.5Q6437 1005 6560 954.5Q6683 904 6884 839Z\"/></g></svg>" + named + '</div>';
      logo = box.lastChild;
      document.body.appendChild(box);
      const svg = logo.firstChild;
      mark = svg.querySelector('.mark');
      brush = svg.querySelector('mask path');
      letters = [...svg.querySelectorAll('.word path')];
      blurs = [...svg.querySelectorAll('feGaussianBlur')];
      length = brush.getTotalLength();
      pxPerUnit = svg.getBoundingClientRect().width / svg.viewBox.baseVal.width;
      // With a word the whole stands in the middle; the logo alone is drawn there first.
      word = logo.querySelector('.efira-splash-word');
      if (word) {
        const whole = logo.getBoundingClientRect(), alone = svg.getBoundingClientRect();
        dx = whole.left + whole.width / 2 - (alone.left + alone.width / 2);
        dy = whole.top + whole.height / 2 - (alone.top + alone.height / 2);
      }
      show(0);
      root.classList.remove('efira-splash-cover');
      for (const kind of ['pointerdown', 'keydown', 'wheel', 'touchstart']) addEventListener(kind, () => { skip = true; }, { once: true, passive: true });
      requestAnimationFrame(tick);
    } catch (e) { done(); }
  };

  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', start);
  else start();
})();
