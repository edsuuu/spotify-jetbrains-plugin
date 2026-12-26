// Confere a página de page/ servida no mesmo subcaminho do GitHub Pages e fotografa cada largura e tema.
import { createServer } from 'node:http';
import { mkdir, readFile, readdir } from 'node:fs/promises';
import { extname, join } from 'node:path';
import { chromium, firefox, webkit } from 'playwright';

const BASE_PATH = '/spotify-jetbrains-plugin/';
const OUTPUT = 'build/page';
const WIDTHS = [320, 375, 768, 1024, 1440, 1920];
const HEIGHTS = { 320: 568, 375: 812, 768: 1024, 1024: 768, 1440: 900, 1920: 1080 };
const TYPES = {
  '.html': 'text/html; charset=utf-8', '.css': 'text/css', '.js': 'text/javascript', '.svg': 'image/svg+xml',
  '.png': 'image/png', '.woff2': 'font/woff2', '.txt': 'text/plain',
};
const TABBABLE = 'a[href], button, input[type=checkbox], input[type=radio]:checked, [tabindex="0"]';

const failures = [];
const check = (isValid, message) => { if (!isValid) failures.push(message); };

const server = createServer(async (request, response) => {
  const { pathname } = new URL(request.url, 'http://localhost');
  const file = pathname === BASE_PATH ? 'index.html' : pathname.slice(BASE_PATH.length);
  try {
    if (!pathname.startsWith(BASE_PATH) || file.includes('..')) throw new Error('fora da página');
    const body = await readFile(join('page', file));
    response.writeHead(200, { 'content-type': TYPES[extname(file)] ?? 'application/octet-stream' }).end(body);
  } catch {
    response.writeHead(404).end();
  }
});
await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
const origin = `http://127.0.0.1:${server.address().port}`;
const url = origin + BASE_PATH;

/** Roda dentro da página: mede rolagem, imagens, textos e alvos. */
function measure() {
  const channels = (color) => color.match(/[\d.]+/g).map(Number);
  const luminance = (color) => {
    const [red, green, blue] = channels(color).slice(0, 3).map((value) => {
      const channel = value / 255;
      return channel <= 0.04045 ? channel / 12.92 : ((channel + 0.055) / 1.055) ** 2.4;
    });
    return 0.2126 * red + 0.7152 * green + 0.0722 * blue;
  };
  const backgroundOf = (element) => {
    for (let node = element; node; node = node.parentElement) {
      const color = getComputedStyle(node).backgroundColor;
      if ((channels(color)[3] ?? 1) === 1) return color;
    }
    return 'rgb(255, 255, 255)';
  };
  const visible = [...document.body.querySelectorAll('*')].filter((element) => element.checkVisibility({ visibilityProperty: true }));
  const hasOwnText = (element) => [...element.childNodes].some((node) => node.nodeType === 3 && node.data.trim() !== '');
  return {
    sideScroll: document.documentElement.scrollWidth - innerWidth,
    images: visible.filter((element) => element.matches('img')).map((image) => ({
      name: image.getAttribute('src'), natural: image.naturalWidth, rendered: image.getBoundingClientRect().width, alt: image.alt,
    })),
    texts: visible.filter((element) => hasOwnText(element) && !element.matches('.skip')).map((element) => {
      const style = getComputedStyle(element);
      const pair = [luminance(style.color), luminance(backgroundOf(element))].sort((first, second) => second - first);
      const range = document.createRange();
      range.selectNodeContents(element);
      const box = range.getBoundingClientRect();
      return {
        text: element.textContent.trim().slice(0, 40),
        contrast: (pair[0] + 0.05) / (pair[1] + 0.05),
        fontSize: parseFloat(style.fontSize),
        isInside: element.closest('.shot, pre') !== null || (box.left >= -1 && box.right <= innerWidth + 1),
      };
    }),
    targets: visible.filter((element) => element.matches('nav a, .button, button, label')).map((element) => ({
      text: element.textContent.trim(), height: element.getBoundingClientRect().height,
    })),
    background: getComputedStyle(document.body).backgroundColor,
  };
}

const shownPanel = (page) => page.locator('.window img').evaluateAll((images) => images
  .filter((image) => image.checkVisibility({ visibilityProperty: true })).map((image) => image.getAttribute('src').replace('media/', '')));

async function openPage(browser, name, options) {
  const context = await browser.newContext({ colorScheme: 'light', reducedMotion: 'reduce', viewport: { width: 1440, height: 900 }, ...options });
  const page = await context.newPage();
  page.on('console', (message) => { if (['error', 'warning'].includes(message.type())) failures.push(`${name}: console: ${message.text()}`); });
  page.on('pageerror', (error) => failures.push(`${name}: ${error}`));
  page.on('request', (request) => check(request.url().startsWith(url), `${name}: pedido fora da página: ${request.url()}`));
  page.on('response', (response) => check(response.ok(), `${name}: ${response.status()} em ${response.url()}`));
  await page.goto(url);
  // Sem JavaScript, o Firefox nunca resolve a promessa.
  if (options.javaScriptEnabled !== false) await page.evaluate(() => document.fonts.ready);
  return page;
}

async function loadLazyImages(page) {
  for (const image of await page.locator('img[loading=lazy]:visible').all()) {
    await image.scrollIntoViewIfNeeded();
    await image.evaluate((element) => element.complete || new Promise((resolve) => { element.onload = element.onerror = resolve; }));
  }
  await page.evaluate(() => scrollTo({ top: 0, behavior: 'instant' }));
}

async function testLayout(browser, browserName) {
  for (const colorScheme of ['light', 'dark']) {
    for (const width of WIDTHS) {
      const name = `${browserName}-${colorScheme}-${width}`;
      const page = await openPage(browser, name, { colorScheme, viewport: { width, height: HEIGHTS[width] } });
      const panel = await page.locator('.window').boundingBox();
      if ([375, 1440].includes(width)) check(panel.y + panel.height <= HEIGHTS[width], `${name}: painel passa da primeira tela (${panel.y + panel.height})`);
      if ([768, 1024, 1440].includes(width)) {
        const text = await page.locator('.intro p').boundingBox();
        const actions = await page.locator('.actions').boundingBox();
        check(actions.y - text.y - text.height <= 24.5, `${name}: vazio de ${actions.y - text.y - text.height}px antes dos botões`);
        check(actions.y + actions.height <= HEIGHTS[width], `${name}: botões passam da primeira tela (${actions.y + actions.height})`);
      }
      await loadLazyImages(page);
      const { sideScroll, images, texts, targets } = await page.evaluate(measure);
      check(sideScroll <= 0, `${name}: rolagem lateral de ${sideScroll}px`);
      check(images.length === 5, `${name}: ${images.length} imagens visíveis`);
      for (const image of images) check(image.natural > 0 && image.rendered <= image.natural && image.alt !== '', `${name}: imagem ${JSON.stringify(image)}`);
      for (const text of texts) check(text.contrast >= 4.5 && text.fontSize >= 16 && text.isInside, `${name}: texto ${JSON.stringify(text)}`);
      for (const target of targets) check(target.height >= 24, `${name}: alvo ${JSON.stringify(target)}`);
      check(await page.evaluate(() => document.getAnimations().length) === 0, `${name}: animação com movimento reduzido`);
      await page.screenshot({ path: `${OUTPUT}/full-${name}.png`, fullPage: true });
      await page.context().close();
    }
  }
}

async function testChoices(browser, browserName) {
  for (const javaScriptEnabled of [true, false]) {
    const name = `${browserName}-${javaScriptEnabled ? 'js' : 'no-js'}`;
    const page = await openPage(browser, name, { javaScriptEnabled });
    check(await page.locator('.command button').count() === (javaScriptEnabled ? 1 : 0), `${name}: botão de copiar`);
    for (const width of ['240', '320', '480']) {
      await page.locator(`#width-${width}`).check();
      const shown = await shownPanel(page);
      check(shown.join() === `painel-tocando-claro-${width}.png`, `${name}: largura ${width} mostra ${shown}`);
    }
    for (const [theme, file, background] of [['dark', 'escuro', 'rgb(20, 18, 11)'], ['light', 'claro', 'rgb(246, 241, 223)'], ['system', 'claro', 'rgb(246, 241, 223)']]) {
      await page.locator(`#theme-${theme}`).check();
      const shown = await shownPanel(page);
      const { background: current, texts } = await page.evaluate(measure);
      check(shown.join() === `painel-tocando-${file}-480.png` && current === background, `${name}: tema ${theme} mostra ${shown} em ${current}`);
      check(texts.length > 60 && texts.every(({ contrast }) => contrast >= 4.5), `${name}: textos no tema ${theme} (${texts.length})`);
    }
    await page.locator('#width-240').focus();
    if (javaScriptEnabled) {
      await page.keyboard.press('ArrowRight');
      check((await shownPanel(page)).join().includes('-320'), `${name}: seta não troca a largura`);
    }
    await page.setViewportSize({ width: 375, height: 812 });
    await page.locator('#width-240').check();
    check(await page.locator('#width-480').isHidden(), `${name}: opção 480 visível no celular`);
    await page.context().close();
  }
}

async function testKeyboard(browser, browserName) {
  const page = await openPage(browser, `${browserName}-keyboard`, { viewport: { width: 375, height: 812 } });
  const total = await page.locator(TABBABLE).evaluateAll((elements) => {
    const visible = elements.filter((element) => element.checkVisibility({ visibilityProperty: true }));
    visible.forEach((element, index) => { element.dataset.order = index; });
    return visible.length;
  });
  for (let index = 0; index < total; index++) {
    await page.keyboard.press('Tab');
    const focused = await page.evaluate(() => {
      const element = document.activeElement;
      const { outlineStyle, outlineWidth } = getComputedStyle(element.matches('[type=radio]') ? element.parentElement : element);
      return { order: element.dataset.order, text: element.textContent.trim().slice(0, 30), outlineStyle, outlineWidth };
    });
    check(focused.order === String(index) && focused.outlineStyle === 'solid' && focused.outlineWidth === '3px', `${browserName}: Tab ${index}: ${JSON.stringify(focused)}`);
  }
  await page.context().close();
}

async function testMotion(browser, browserName) {
  const page = await openPage(browser, `${browserName}-motion`, { reducedMotion: 'no-preference' });
  await page.screenshot({ path: `${OUTPUT}/motion-${browserName}-load.png` });
  await page.waitForTimeout(1000);
  for (const width of ['480', '240']) {
    await page.locator(`#width-${width}`).check();
    await page.waitForTimeout(400);
    check((await page.locator('.window').boundingBox()).width === Number(width), `${browserName}: moldura não chegou a ${width}`);
    await page.screenshot({ path: `${OUTPUT}/motion-${browserName}-width-${width}.png` });
  }
  const markers = () => page.evaluate(() => document.getAnimations().filter(({ animationName }) => animationName === 'request').map(({ playState }) => playState).join());
  await page.waitForTimeout(200);
  check(await markers() === 'paused,paused', `${browserName}: marcadores fora da tela: ${await markers()}`);
  await page.locator('.cadence').scrollIntoViewIfNeeded();
  await page.waitForTimeout(1200);
  check(await markers() === 'running,running', `${browserName}: marcadores na tela: ${await markers()}`);
  await page.locator('#pause').check();
  check(await markers() === 'paused,paused', `${browserName}: marcadores não param: ${await markers()}`);
  for (const selector of ['.states', '.rhythm', '.backoff', '.install']) {
    await page.locator(selector).evaluate((element) => scrollTo({ top: element.offsetTop - 80, behavior: 'instant' }));
    await page.waitForTimeout(300);
    await page.screenshot({ path: `${OUTPUT}/motion-${browserName}-${selector.slice(1)}.png` });
  }
  await page.context().close();
}

async function testCopy(browser) {
  const page = await openPage(browser, 'chromium-copy', { permissions: ['clipboard-read', 'clipboard-write'] });
  await page.getByRole('button', { name: 'Copiar' }).click();
  await page.getByRole('button', { name: 'Copiado' }).waitFor();
  check(await page.evaluate(() => navigator.clipboard.readText()) === await page.locator('.command code').textContent(), 'copiar: texto errado');
  await page.getByRole('button', { name: 'Copiar', exact: true }).waitFor();
  await page.context().close();
}

async function testFiles() {
  const html = await readFile('page/index.html', 'utf8');
  const css = await readFile('page/style.css', 'utf8');
  for (const forbidden of [/\/Users\//, /[\w.]+@[\w-]+\.\w/, /fonts\.googleapis/, /\bcdn\b/i, /1DB954/i]) check(!forbidden.test(html + css), `texto proibido: ${forbidden}`);
  const paths = [...html.matchAll(/(?:href|src)="([^"]+)"/g), ...css.matchAll(/url\("([^"]+)"\)/g)].map((match) => match[1]);
  for (const path of new Set(paths)) {
    if (path.startsWith('https://')) continue;
    if (path.startsWith('#')) check(html.includes(`id="${path.slice(1)}"`), `âncora sem destino: ${path}`);
    else check(!path.startsWith('/') && (await fetch(url + path)).ok, `arquivo ausente ou absoluto: ${path}`);
  }
  check((await readdir('page/fonts')).filter((file) => file.endsWith('OFL.txt')).length === 2, 'licença de fonte ausente');
}

await mkdir(OUTPUT, { recursive: true });
await testFiles();
for (const browserType of [chromium, firefox, webkit]) {
  const browser = await browserType.launch();
  for (const test of [testLayout, testChoices, testKeyboard, testMotion]) {
    console.log(`${browserType.name()}: ${test.name}`);
    await test(browser, browserType.name());
  }
  if (browserType === chromium) await testCopy(browser);
  await browser.close();
}
server.close();

console.log(failures.length === 0 ? 'A página passou em tudo.' : failures.join('\n'));
process.exitCode = failures.length === 0 ? 0 : 1;
