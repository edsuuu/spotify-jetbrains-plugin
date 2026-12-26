// Fotografa a página de retorno do login e reprova rolagem lateral, texto miúdo e contraste abaixo de AA.
import { resolve } from 'node:path';
import { pathToFileURL } from 'node:url';
import { chromium, firefox, webkit } from 'playwright';

const failures = [];

/** Roda dentro da página: mede cada texto contra o fundo do body. */
function measure() {
  const luminance = (color) => {
    const [red, green, blue] = color.match(/[\d.]+/g).slice(0, 3).map((value) => {
      const channel = value / 255;
      return channel <= 0.04045 ? channel / 12.92 : ((channel + 0.055) / 1.055) ** 2.4;
    });
    return 0.2126 * red + 0.7152 * green + 0.0722 * blue;
  };
  const background = luminance(getComputedStyle(document.body).backgroundColor);
  const texts = [...document.querySelectorAll('h1, p')].map((element) => {
    const style = getComputedStyle(element);
    const pair = [luminance(style.color), background].sort((first, second) => second - first);
    const box = element.getBoundingClientRect();
    return {
      text: element.textContent,
      contrast: (pair[0] + 0.05) / (pair[1] + 0.05),
      fontSize: parseFloat(style.fontSize),
      isInside: box.left >= 0 && box.right <= innerWidth && element.scrollWidth <= element.clientWidth,
    };
  });
  return { hasSideScroll: document.documentElement.scrollWidth > innerWidth, background, texts };
}

for (const browserType of [chromium, firefox, webkit]) {
  const browser = await browserType.launch();
  for (const colorScheme of ['light', 'dark']) {
    for (const width of [320, 768, 1280, 1920]) {
      const page = await browser.newPage({ colorScheme, viewport: { width, height: Math.min(1080, Math.max(568, width)) } });
      for (const name of ['callback-ok', 'callback-erro']) {
        const shot = `${name}-${browserType.name()}-${colorScheme}-${width}`;
        await page.goto(pathToFileURL(resolve('build/telas', `${name}.html`)).href);
        await page.screenshot({ path: `build/retorno/${shot}.png` });
        const { hasSideScroll, background, texts } = await page.evaluate(measure);
        if (hasSideScroll) failures.push(`${shot}: rolagem lateral`);
        if (background > 0.5 !== (colorScheme === 'light')) failures.push(`${shot}: fundo não segue o esquema`);
        for (const { text, contrast, fontSize, isInside } of texts) {
          if (contrast < 4.5 || fontSize < 16 || !isInside) {
            failures.push(`${shot}: "${text}" contraste ${contrast.toFixed(2)}, ${fontSize}px, dentro: ${isInside}`);
          }
        }
      }
      await page.close();
    }
  }
  await browser.close();
}

console.log(failures.length === 0 ? 'Todas as páginas passaram.' : failures.join('\n'));
process.exitCode = failures.length === 0 ? 0 : 1;
