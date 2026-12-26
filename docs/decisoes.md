# Decisões

Cada entrada: opções, escolha e motivo.

## 1. Métodos-ponte do Kotlin (causa dos avisos do Verifier)

- Opções: (a) `jvmDefault = NO_COMPATIBILITY` no compilador; (b) reescrever as fábricas em Java; (c) justificar os avisos na página.
- Escolha: (a).
- Motivo: uma linha remove a causa. As pontes só servem a quem compila contra o plugin com Kotlin antigo, e ninguém compila contra este plugin. Prova e tabela em `docs/plano.md`.

## 2. IDE usada para compilar

- Opções: (a) só IDE local, como era; (b) só IDE baixada; (c) propriedade `platformVersion` escolhe a baixada, sem ela vale a local.
- Escolha: (c). O CI compila contra a 2026.1.
- Motivo: o Mac não baixa IDE; o CI não tem IDE instalada. Compilar o ZIP contra a versão mais antiga suportada impede usar API que só existe na mais nova.

## 3. Um poller para a IDE inteira

- Opções: (a) manter um poller por painel e por widget; (b) serviço de aplicação com um poller e assinantes.
- Escolha: (b).
- Motivo: o número de requisições deixa de crescer com o número de projetos abertos, e a espera do 429 passa a valer para todos.

## 4. Botões do player

- Opções: (a) `JButton` com caractere Unicode; (b) ações em `ActionToolbar` com ícone SVG.
- Escolha: (b).
- Motivo: o caractere depende da fonte do sistema. A barra de ações já traz tema, alta densidade, dica e foco da plataforma, com menos código próprio.

## 5. Idioma

- Escolha: tela em português (regra do projeto); descrição, notas e textos do Marketplace em inglês (exigência do revisor).
- Traduzir a tela fica em pendências.

## 6. `org.gradle.java.home` fora do repositório

- Escolha: apagar a linha e usar `JAVA_HOME` no comando local.
- Motivo: o caminho só existe em uma máquina e quebra o CI.

## 7. Plugin Verifier no CI

- Execução de base (Actions 51868120158, sem a correção, código da 1.0.1): em 2026.1.5.3, 2026.2.7 e 2026.3.2 o veredito foi `Compatible. 6 usages of deprecated API. 6 usages of experimental API`, igual ao do Marketplace. A lista é a mesma nas três e nenhum uso ficou fora do previsto:

| Classe do plugin | Método da plataforma | Marcação | Usos |
|---|---|---|---|
| `SpotifyToolWindowFactory` | `ToolWindowFactory.isApplicable(Project)` | depreciado | sobrescrito e chamado |
| `SpotifyToolWindowFactory` | `ToolWindowFactory.isDoNotActivateOnStart()` | depreciado | sobrescrito e chamado |
| `SpotifyStatusBarWidget` | `StatusBarWidget.getPresentation(PlatformType)` | depreciado | sobrescrito e chamado |
| `SpotifyToolWindowFactory` | `ToolWindowFactory.manage(...)` | experimental | sobrescrito e chamado |
| `SpotifyToolWindowFactory` | `ToolWindowFactory.getAnchor()` | experimental | sobrescrito e chamado |
| `SpotifyToolWindowFactory` | `ToolWindowFactory.getIcon()` | experimental | sobrescrito e chamado |

- Depois da correção (Actions 51868865259): `Compatible`, sem nenhum uso depreciado ou experimental, em 2026.1.5, 2026.1.5.3, 2026.2.2, 2026.2.7 e 2026.3.2. O sétimo uso depreciado que o Marketplace contou em 2026.1.5 e 2026.2.2 não foi identificado pelo nome, porque a execução de base não incluía essas duas; com a correção ele também sumiu.
- Sintaxe escolhida (IntelliJ Platform Gradle Plugin 2.18.1): `intellijIdea(versão)` nas dependências; `pluginVerification { ides { create(IntelliJPlatformType.IntellijIdea, versão) } }`; `failureLevel = listOf(FailureLevel...)`. As versões vêm de `-PplatformVersion` e `-PverifyIde`.
- `failureLevel` derruba o CI em: problema de compatibilidade, uso depreciado, marcado para remoção, experimental, interno, só para sobrescrita, não extensível e plugin inválido. Ficam de fora os avisos de estrutura e `NOT_DYNAMIC`, que não fazem parte do pedido.
- A matriz tem cinco IDEs: a última correção de cada linha e também 2026.1.5 e 2026.2.2, onde o Marketplace contou sete usos depreciados.
- O cache do Gradle no CI não guarda a IDE baixada: são vários GB por versão.

## 8. Sobrescritas apagadas na fábrica do widget

- `isAvailable`, `disposeWidget` e `canBeEnabledOn` repetiam o padrão de `StatusBarWidgetFactory`, conferido na fonte do ramo 261 e no bytecode da 262.

## 9. Travas do serviço de autenticação

- Opções: (a) uma trava para tudo, como era; (b) uma trava para a memória e outra só para a renovação.
- Escolha: (b). Conectar, Desconectar e a tela usam só a trava da memória, que nunca é segurada durante a rede.
- Consequência: a renovação que termina depois de um Desconectar é descartada. O mesmo vale para o login que ainda estava trocando o código.

## 10. Cofre de senhas

- O refresh token é lido uma vez, em segundo plano, quando o serviço nasce, e fica em memória. `isAuthorized()` responde pela memória.
- Gravar e apagar vão para uma fila de uma thread só, na ordem em que foram pedidos.
- Releitura só em dois casos: a leitura deu erro (entrada 28) ou o Spotify respondeu `invalid_grant`. Outra IDE aberta usa o mesmo cofre e pode já ter trocado o token; se houver outro guardado, ele é usado, senão a conta é desconectada.

## 11. Espera depois de falha

- Falha de rede, renovação recusada e 401 que persiste depois de renovar: 5, 10, 20, 40 e 60 s. A primeira falha da série vai para o log como aviso, as seguintes como depuração.
- A espera segura só o que se repete sozinho. O clique da pessoa tenta na hora, para a rede que voltou não parecer fora do ar por até 60 s.
- O 429 segura tudo, inclusive o clique, pelo tempo do `Retry-After`.
- Um 5xx da API conta como falha, mas não aciona a espera: o ciclo continua em 1 s, como era.

## 12. Host do Redirect URI

- Escolha: só IP literal de loopback. `localhost` também é recusado, com mensagem que mostra o endereço padrão.
- Motivo: resolver nome faria rede na thread de tela e poderia levar a porta para fora da máquina.

## 13. Painel e widget já no serviço único

- O plano deixava a troca para a etapa 3. Foi feita na 2 porque o retorno das leituras mudou, e adaptar os dois pollers antigos daria mais código do que apagá-los.
- O painel assina quando aparece e larga a assinatura quando some. O visual não mudou; a linha de estado da falha fica para a etapa 3.
- A fila só é refeita na lista quando muda (T1) e o mapa de favoritos é trocado a cada consulta (T9).

## 14. O que foi testado nesta etapa

- `SpotifyNetworkTest` usa um servidor HTTP local, um cofre falso e um navegador falso.
- Não testado: login real com conta Spotify, reprodução e fila de verdade.

## 15. Ícones próprios e cor de item ativo

- O plano pedia três SVG e a cor ativa em `JBColor`. São quatro SVG com variante `_dark` (`shuffle`, `shuffleOn`, `heart`, `heartFilled`) e a cor ativa está neles: `#117A37` no claro e `#1DB954` no escuro.
- Motivo: a variante `_dark` é o jeito da plataforma de trocar a cor de um ícone com o tema. Um `JBColor` ao lado seria código sem uso.
- O estado ligado também ganha o fundo de botão marcado da plataforma, então não depende só da cor. O teste mede 3:1 contra os fundos do tema e contra esse fundo.

## 16. Texto secundário

- O cinza de ajuda da plataforma fica abaixo de 4,5:1 nos dois temas padrão. Artista e tempos usam `#5A5D6B` no claro e `#A8ADBD` no escuro, com teste. As instruções das configurações passam a usar a cor normal de texto.
- "Fila vazia" usa a mesma cor desde a etapa 5. Botão desligado continua com a cor da plataforma.

## 17. Teclado e nomes de fora

- A plataforma só deixa focar os botões da barra de ações com leitor de tela ligado. O painel liga o foco sempre; a barra de espaço aciona o botão e Enter toca a faixa escolhida na fila.
- Nome de faixa e de artista vem de fora: a tela não interpreta HTML neles, nem no texto nem na dica.

## 18. Estados sem faixa

- "Nada tocando": o Spotify respondeu 204. "Faixa não informada": há reprodução, mas sem os dados da faixa. "Reprodução indisponível": falhou antes de haver qualquer faixa para mostrar. O motivo aparece inteiro no rodapé, quebrando a linha.

## 19. Capas

- A imagem é a menor que cobre os pixels da tela, baixada pelo cliente HTTP do serviço. Capa que falhou só é pedida de novo 30 s depois.
- O limite de 20 s passou a valer até o fim da resposta em toda chamada HTTP do plugin. O limite do `HttpRequest` para de contar quando chega o cabeçalho, e um corpo preso pararia a consulta única da IDE.

## 20. Configurações

- Clicar de novo em Conectar recomeça o login, e o fim da tentativa anterior não muda mais a tela.
- Campo Redirect URI vazio volta para o endereço padrão ao aplicar, à vista da pessoa.
- Os campos ocupam a largura toda: com 40 colunas fixas, o Redirect URI encolhia para poucas letras em janela estreita.

## 21. Página de retorno do login

- Cores do editor da IDE, claro e escuro. A barra de progresso atravessa a tela: cheia no sucesso, parada no meio no erro. Texto à esquerda numa coluna centralizada. A página não tem controle nenhum, então a regra de 44 px não se aplica.

## 22. Prova das telas

- `SpotifyPanelTest` monta o painel fora da IDE com o tema novo da plataforma, claro e escuro, e grava PNG em `build/telas`. A pintura é em 1x: em 2x, sem janela, o Swing mede o texto numa escala e desenha em outra, e cortava o último dígito dos tempos.
- `test { forkEvery = 1 }`: os ícones precisam ser ligados antes de a plataforma de teste carregar os vazios.
- `.github/scripts/screenshot-callback.mjs` fotografa a página de retorno em Chromium, Firefox e WebKit e reprova rolagem lateral, texto abaixo de 16 px e contraste abaixo de 4,5:1.
- Resultado (Actions 51876370921): testes, 28 pinturas e 48 fotos passaram e foram olhadas; o Verifier deu `Compatible`, sem uso depreciado nem experimental, nas cinco IDEs.
- Não testado: aparência e uso dentro da IDE real, nos dois temas; assinatura do painel ao aparecer e sumir; troca de tema com a janela aberta; foco por Tab de verdade; tela de alta densidade.

## 23. Material da versão 1.0.2

- A versão existe só no `build.gradle.kts`; o Gradle escreve a tag no `plugin.xml` do ZIP.
- Ícone do plugin: triângulo de tocar e linhas de código, em roxo. Sem o verde e sem os arcos do Spotify, para não parecer a marca.
- Capturas em 1280 x 800. A JetBrains cita dois tamanhos, este e o mínimo de 1200 x 760; o maior atende aos dois.
- O Getting Started cita os botões em português com a tradução ao lado, porque a tela é em português.
- O Getting Started pede Spotify Premium para tudo: desde 2026 o Spotify exige Premium para usar app em Development Mode, que é o caso de cada pessoa que instala.

## 24. Favorito nas rotas `/me/library`

- Opções: (a) manter `/me/tracks`; (b) trocar pelas rotas novas; (c) tentar a nova e cair na antiga.
- Escolha: (b). O Spotify [retirou](https://developer.spotify.com/documentation/web-api/tutorials/february-2026-migration-guide) as antigas, e quem cria o Client ID hoje não tem acesso a elas.
- [Salvar](https://developer.spotify.com/documentation/web-api/reference/save-library-items), [remover](https://developer.spotify.com/documentation/web-api/reference/remove-library-items) e [consultar](https://developer.spotify.com/documentation/web-api/reference/check-library-contains) recebem `uris` na URL, até 40. Os escopos do plugin não mudam: `user-library-modify` cobre faixa e episódio. A página da consulta lista também escopos de seguidores e de playlist, sem dizer a que tipo cada um se aplica; o plugin só consulta faixa e episódio.
- O mapa de favoritos passou de id para uri. Arquivo local continua sem favorito.
- Não testado com conta real, nem com Client ID anterior a 11/02/2026.

## 25. Descrição do Marketplace

- Era "Requires a Spotify account"; virou "Requires Spotify Premium and your own Spotify app". O [Spotify exige Premium](https://developer.spotify.com/blog/2026-02-06-update-on-developer-access-and-platform-security) para todo app em Development Mode, então a frase antiga levava a pessoa a instalar algo que não funcionaria.

## 26. Build contra IDE instalada

- O PhpStorm 2026.2 traz metadados de um Kotlin mais novo que o 2.2.20 do projeto, e o comando padrão do README falhava.
- Opções: (a) subir o Kotlin; (b) `-Xskip-metadata-version-check` só quando a IDE é a instalada.
- Escolha: (b). O ZIP de envio sai da IDE baixada, que não recebe a opção, e o compilador já provado no Verifier não muda.

## 27. Fechamento da 1.0.2

- Actions 51879317296, commit `fa65059`: testes, ZIP, página de retorno e as cinco IDEs passaram. O ZIP dessa execução não serve mais para o envio: as entradas 28 e 29 mudaram o código. O caminho atual está em [envio.md](envio.md).
- Verifier: `Compatible`, 0 usos depreciados e 0 experimentais em 2026.1.5, 2026.1.5.3, 2026.2.2, 2026.2.7 e 2026.3.2.
- 28 pinturas e 48 fotos olhadas, sem corte, rolagem lateral ou texto ativo abaixo do contraste AA. Botões desligados seguem a cor da plataforma.
- Varredura por chave, e-mail, nome completo e caminho de usuário nos arquivos e no histórico: nada encontrado.

## 28. Erro de leitura do cofre

- Cofre bloqueado ou acesso negado não chega como exceção: `PasswordSafe.get` devolve `ACCESS_TO_KEY_CHAIN_DENIED` ou `CANNOT_UNLOCK_KEYCHAIN`, e `getPassword` transforma as duas em nulo, igual a cofre vazio. Conferido no bytecode da 262. O plugin agora compara com as duas constantes, que são públicas e sem marcação.
- Opções de nova tentativa: (a) reler a cada consulta, como na 1.0.1; (b) a espera de 5 a 60 s da rede; (c) espera própria de 2, 4, 8, 16 e 32 minutos.
- Escolha: (c), na mesma fila de uma thread. A plataforma repete a negativa por um minuto contado da última leitura, então uma espera menor nunca sairia dela; e cada leitura depois disso pode abrir o pedido de senha do sistema. Custo: destravado o cofre, a conta volta só na próxima tentativa. Conectar continua valendo na hora.
- Login ou Desconectar encerram as tentativas, mesmo com uma leitura em andamento.
- `invalid_grant` com o cofre ilegível: antes apagava o cofre, e com ele o token que outra IDE podia ter guardado. Agora só a memória é limpa e a leitura fica marcada.
- A nota da versão não cita isto: o defeito nasceu na 1.0.2 e nunca foi publicado.

## 29. Favorito mudado durante a consulta

- Opções: (a) contador de mudanças; (b) comparar a referência do mapa de favoritos antes e depois da consulta.
- Escolha: (b). Favoritar sempre cria um mapa novo, então a referência já diz se houve mudança. A resposta antiga é descartada inteira e a consulta seguinte, três ciclos depois, vale.
- O defeito existia na 1.0.1, por isso entrou nas notas.

## 30. Imagens do README

- `docs/painel-claro.png` e `docs/painel-escuro.png` são as pinturas `painel-tocando-*-480.png` do artefato `telas` do CI, com faixas fictícias. Não são capturas da IDE; as da página do Marketplace continuam com o dono.

## 31. Navegadores do CI pela imagem do Playwright

- A execução 51882829214 estourou os 20 minutos no `playwright install --with-deps`, antes do teste: o espelho do Ubuntu entregou os 140 MB de pacotes a 49 kB/s. Na execução anterior foram 62 MB/s.
- Opções: (a) limite maior; (b) cache dos navegadores; (c) imagem oficial do Playwright.
- Escolha: (c). Nesse ritmo (a) pediria uns 48 minutos só de download, e (b) não cobre os pacotes do apt. Custo: a versão aparece na imagem e no `npm install`, e as duas sobem juntas.

## 32. Página do projeto

- Fica em `page/`, estática, com teste em `page.yml` (Chromium, Firefox e WebKit) e publicação em `pages.yml`. O Pages é ligado pelo dono.
- Prints: 14 pinturas do artefato `telas` da execução 51969440104, commit `a913aa0`, sem edição. Aparecem em 1x, no tamanho nativo, porque pintar em 2x corta texto (entrada 22).
- Tema e largura: rádios com `:has()` e `light-dark()`, para funcionar sem JavaScript. A escolha não fica guardada entre visitas.
- A opção de 480 px some abaixo de 560 px de tela; quem já tinha marcado volta a ver a de 320.
- No celular, os prints das configurações têm rolagem própria. Reduzir deixaria o texto deles ilegível.
- Barra de estado: só em texto, porque nenhum teste a pinta.
- Os marcadores do ritmo piscam sem parar, então há uma caixa para pará-los. Com movimento reduzido eles nem começam.
- Fontes Sofia Sans e Sofia Sans Extra Condensed, OFL 1.1, de `google/fonts`, recortadas para latim. A licença de cada uma está em `page/fonts/`.
- O aviso da loja cita a 1.0.1, lida na API do Marketplace em 26/12/2026. Quando a 1.0.2 for publicada, a seção "Instalar pelo arquivo" muda.
- Título da dobra em três linhas, não quatro: as três têm quase a mesma largura e deixam texto e botões na primeira tela em 1440 x 900.
- Painel ao lado do título a partir de 1000 px de tela, não 1100: em 1024 x 768 o título na largura toda empurrava os botões para fora da primeira tela.
- A lista do que o painel faz não tem número, porque não há ordem entre os itens. Só os passos da instalação são numerados.
- O print do aviso de endereço recusado saiu: o teste escreve o aviso à força sobre o endereço certo, um estado que o plugin não produz. O texto já explica o caso.
- O comando de download passa a execução verde mais recente da `main`. Sem o número, o `gh` pega o artefato `plugin` mais novo de qualquer branch, mesmo de execução reprovada.
- `pages.yml` chama `page.yml` antes de publicar, então uma página reprovada não vai ao ar. O teste na `main` passou a rodar só por ali.
