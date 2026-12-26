# Envio da versão 1.0.2 ao Marketplace

O envio é manual e só o dono faz. Os textos prontos, em inglês, estão em [marketplace.md](marketplace.md).

## 1. Baixar o ZIP

1. Abra a lista de execuções do workflow [Verificar](https://github.com/edsuuu/spotify-jetbrains-plugin/actions/workflows/verificar.yml), com a sua conta do GitHub conectada.
2. Entre na execução mais recente da branch `work/marketplace` e confira que todos os trabalhos estão verdes, inclusive os cinco `verify`.
3. Em **Artifacts**, baixe `plugin`.
4. O GitHub entrega um `plugin.zip` com o `edsuuu-1.0.2.zip` dentro. Abra só o de fora. O arquivo do envio é o `edsuuu-1.0.2.zip`, fechado.

Pelo terminal, a pasta `envio` já recebe o ZIP certo:

```bash
gh run list -R edsuuu/spotify-jetbrains-plugin -w verificar.yml -b work/marketplace -L 1
gh run download <id> -R edsuuu/spotify-jetbrains-plugin -n plugin -D envio
```

## 2. Conferir na IDE real, dois minutos

Faça antes de enviar: nenhum teste automático usa uma conta Spotify de verdade. Instale em **Settings > Plugins > engrenagem > Install Plugin from Disk…** e escolha o `edsuuu-1.0.2.zip`.

- [ ] **Login:** em **Settings > Tools > Spotify Player**, clicar em **Conectar ao Spotify**, autorizar no navegador e ver "Conectado" nas configurações.
- [ ] **Tocar:** com música em algum aparelho, a faixa, a capa e a barra de progresso aparecem no painel.
- [ ] **Pausar:** o botão pausa e volta a tocar.
- [ ] **Fila:** a lista aparece; clicar numa faixa toca ela.
- [ ] **Favorito:** o coração salva e remove a faixa. Confira também no aplicativo do Spotify, de preferência com um Client ID criado depois de 11/02/2026 (veja o aviso abaixo).
- [ ] **Barra de estado:** a faixa atual aparece e o clique abre o painel.
- [ ] **Tema claro:** textos, ícones e coração legíveis.
- [ ] **Tema escuro:** trocar o tema com o painel aberto e conferir de novo.

Se algo falhar, não envie: a versão enviada não pode ser editada depois, só substituída por outra de número maior.

> **Aviso sobre o favorito.** O Spotify [retirou](https://developer.spotify.com/documentation/web-api/tutorials/february-2026-migration-guide) as rotas `/me/tracks` de salvar, remover e consultar, trocadas por `/me/library`. O plugin ainda usa as antigas. A [mudança](https://developer.spotify.com/blog/2026-02-06-update-on-developer-access-and-platform-security) vale para Client ID criado a partir de 11/02/2026; para os anteriores foi adiada, sem data. Com um Client ID antigo o favorito pode funcionar e mesmo assim falhar para quem instalar agora.

## 3. Enviar

1. Entre na [página do plugin](https://plugins.jetbrains.com/plugin/33025-spotify-player) com a conta que administra o plugin.
2. Clique em **Upload Update** e escolha o `edsuuu-1.0.2.zip`.
3. Deixe o canal **Stable** e não marque a opção de esconder a versão.
4. Confirme. O Marketplace lê do próprio ZIP a versão, a descrição, as notas e o ícone.

## 4. Preencher a página

Na administração do plugin, com os textos de [marketplace.md](marketplace.md):

- [ ] **Description** e **What's New:** vêm do ZIP. Cole só se a página mostrar outro texto. Em **General Information** dá para escolher se a descrição vem do `plugin.xml` ou da página. O inglês fica na primeira linha: foi exigência do revisor.
- [ ] **Getting Started:** cole o bloco inteiro; o campo aceita HTML.
- [ ] **Technical Information:** links de código-fonte e de issues.
- [ ] **Media:** suba as quatro capturas, na ordem da tabela. Já existe uma imagem publicada: troque-a se mostrar nome de projeto ou arquivo seu.

Os nomes dos campos vêm da [documentação do Marketplace](https://plugins.jetbrains.com/docs/marketplace/best-practices-for-listing.html); a área de administração não foi aberta para conferir.

Para capturar no Mac: `Shift + Command + 5`, seleção de 1280 x 800, só com a janela da IDE dentro. Em tela Retina o arquivo sai com 2560 x 1600, na mesma proporção.

## 5. Conferir o Verifier do Marketplace

1. Depois do envio, abra a versão 1.0.2 na lista de versões do plugin e veja o resultado da verificação de compatibilidade.
2. O esperado é `Compatible`, sem linha de "deprecated API" nem de "experimental API". Foi o que o mesmo Verifier deu no GitHub Actions; os relatórios estão nos artefatos `verifier-<versão da IDE>`.
3. Se aparecer algum uso, compare o nome do método com a tabela da entrada 7 de [decisoes.md](decisoes.md) e com o relatório da mesma versão de IDE.

A versão passa por revisão da JetBrains antes de ficar pública. Se não chegar resposta em dois dias úteis, a [documentação](https://plugins.jetbrains.com/docs/marketplace/plugin-updates.html) manda procurar o suporte do Marketplace.
