const COPIED_MS = 2000;

function addCopyButton(command) {
  const button = document.createElement('button');
  button.type = 'button';
  button.textContent = 'Copiar';
  button.setAttribute('aria-live', 'polite');

  button.addEventListener('click', async () => {
    const code = command.querySelector('code');
    try {
      await navigator.clipboard.writeText(code.textContent);
      button.textContent = 'Copiado';
    } catch (error) {
      console.info('Área de transferência indisponível', error);
      getSelection().selectAllChildren(code);
      button.textContent = 'Texto selecionado';
    }
    setTimeout(() => { button.textContent = 'Copiar'; }, COPIED_MS);
  });

  command.append(button);
}

document.querySelectorAll('.command').forEach(addCopyButton);

const rhythm = document.querySelector('.rhythm');
new IntersectionObserver(([entry]) => {
  rhythm.classList.toggle('is-offscreen', !entry.isIntersecting);
}).observe(rhythm);
