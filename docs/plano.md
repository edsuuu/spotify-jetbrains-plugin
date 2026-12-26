# Plano da versão 1.0.2

## Objetivo

Deixar a 1.0.2 pronta para envio manual ao JetBrains Marketplace:

1. Plugin Verifier com zero uso de API depreciada e experimental no IntelliJ 2026.1, 2026.2 e 2026.3, provado no GitHub Actions.
2. Defeitos de autenticação, renovação de token, threads, falha de rede, fechamento de projeto e tema corrigidos.
3. ZIP gerado como artefato do CI, textos da página em inglês e passo a passo de envio em `docs/`.

Fora do escopo: publicar, pedir token, abrir PR, mexer na `main`.

## Causa dos 6 + 6 avisos do Marketplace (já provada)

O código-fonte não chama nenhuma API depreciada ou experimental. Os avisos vêm de métodos-ponte que o compilador Kotlin gera.

`ToolWindowFactory` e `StatusBarWidget` são interfaces Kotlin da plataforma com métodos padrão. No modo padrão do Kotlin 2.2 (`-jvm-default=enable`) cada classe que implementa a interface ganha uma cópia de todo método padrão, que só chama o da interface. O Verifier conta cada cópia duas vezes: uma sobrescrita e uma chamada.

Prova: `javap -p -c` no `edsuuu-1.0.1.jar` instalado na IDE local mostrou estes métodos, que não existem no fonte:

| Classe | Método-ponte | Marcação na plataforma |
|---|---|---|
| `SpotifyToolWindowFactory` | `isApplicable(Project)` | depreciado |
| `SpotifyToolWindowFactory` | `isDoNotActivateOnStart()` | depreciado |
| `SpotifyStatusBarWidget` | `getPresentation(PlatformType)` | depreciado |
| `SpotifyToolWindowFactory` | `manage(...)` | experimental |
| `SpotifyToolWindowFactory` | `getAnchor()` | experimental |
| `SpotifyToolWindowFactory` | `getIcon()` | experimental |

3 depreciados x 2 = 6 e 3 experimentais x 2 = 6, o mesmo número do e-mail. As marcações foram lidas com `javap -v` nas classes da plataforma 262 local.

Correção: compilar com `jvmDefault = JvmDefaultMode.NO_COMPATIBILITY`, que não gera as pontes. Documentação oficial: "What's new in Kotlin 2.2", seção sobre geração de métodos padrão de interface (`-jvm-default`).

Não explicado: o sétimo uso depreciado visto só no 2026.1.5 e no 2026.2.2. A execução de base da etapa 1 mostra a lista real do Verifier.

## Defeitos achados

Caminhos relativos a `src/main/kotlin/com/edsuuu/spotify/`.

### Build e empacotamento

| # | Onde | Defeito |
|---|---|---|
| B1 | `gradle.properties:2` | `org.gradle.java.home` aponta para um caminho do Homebrew. Quebra o build em qualquer outra máquina e no CI. |
| B2 | `build.gradle.kts:19-24` | Só compila contra uma IDE instalada (`local`). O CI não tem como compilar, e o plugin declara `sinceBuild 261` mas é compilado contra a 262. |
| B3 | `build.gradle.kts` | Sem `pluginVerification`: a tarefa `verifyPlugin` não tem IDE para rodar. Sem `.github/workflows`. |
| B4 | `build.gradle.kts:10`, `plugin.xml:4` | Versão escrita em dois lugares. |
| B5 | `README.md:48,62,71` | Cita `edsuuu-1.0.0.zip`. |
| B6 | `ui/SpotifyStatusBarWidget.kt:23,25,26` | Três sobrescritas iguais ao padrão da plataforma (`isAvailable`, `disposeWidget`, `canBeEnabledOn`). Código morto. |

### Autenticação e token

| # | Onde | Defeito |
|---|---|---|
| A1 | `api/SpotifyAuthService.kt:46,54,61` | `getValidAccessToken`, `logout` e `authorize` dividem a mesma trava. A renovação faz rede com a trava presa (até 35 s). Clicar em Conectar ou Desconectar nessa hora congela a IDE. |
| A2 | `api/SpotifyAuthService.kt:44,225` | `isAuthorized()` lê o cofre do sistema (PasswordSafe) a cada chamada: uma vez por segundo por painel, a cada 5 s por widget, e na thread de tela em `SpotifyConfigurable.kt:115`. |
| A3 | `api/SpotifyAuthService.kt:184-189,210` | Falha de rede ou `invalid_client` na renovação não tem espera: nova tentativa a cada segundo, com `log.warn` e pilha a cada vez. |
| A4 | `settings/SpotifyConfigurable.kt:130-134` | Trocar o Client ID mantém o refresh token do app antigo. A renovação falha para sempre. |
| A5 | `api/SpotifyAuthService.kt:76,89` | O servidor de retorno abre no host que vier do Redirect URI. Um host que não seja de loopback expõe a porta na rede. |
| A6 | `api/SpotifyAuthService.kt:149,241-242` | `error` da URL e `error_description` do Spotify entram no HTML sem escape. |
| A7 | `settings/SpotifyConfigurable.kt:100,107` | O botão Conectar fica desligado até o retorno. Se a pessoa fecha a aba do navegador, espera 3 minutos. Se fecha as configurações, um diálogo de aviso aparece do nada 3 minutos depois. |
| A8 | `api/SpotifyAuthService.kt:29,39` | O serviço não é `Disposable`: o servidor de retorno fica aberto se o plugin for descarregado no meio do login. |
| A9 | `api/SpotifyApiClient.kt:111` | Resposta 401 não descarta o access token em memória. Acesso revogado no Spotify vira "Nada tocando" por até uma hora. |

### Rede e polling

| # | Onde | Defeito |
|---|---|---|
| R1 | `ui/SpotifyPanel.kt:112`, `ui/SpotifyStatusBarWidget.kt:49` | Cada projeto aberto cria dois pollers e dois `HttpClient`. Três projetos fazem cerca de 5 requisições por segundo e levam a 429. O painel segue pesquisando com a janela escondida. |
| R2 | `api/SpotifyApiClient.kt:27,81` | A espera do 429 é por instância: painel e widget não a dividem. |
| R3 | `api/SpotifyApiClient.kt:36-41`, `ui/SpotifyPanel.kt:259-272` | Falha de rede, 429 e 5xx voltam `null`, igual a "nada tocando". A tela pisca para "Nada tocando", some a capa e a fila esvazia. |
| R4 | `api/SpotifyApiClient.kt:108-109` | Sem token ou em espera de 429 a mensagem é "Sem conexão com o Spotify". |
| R5 | `api/SpotifyApiClient.kt:103` | Sem rede: `log.warn` com pilha a cada segundo. |
| R6 | `ui/SpotifyPanel.kt:343,356` | `ImageIO.read(URL)` não tem tempo limite. Conexão presa segura uma thread do pool para sempre. |
| R7 | `ui/SpotifyPanel.kt:274` | `catch` vazio esconde qualquer erro do ciclo. |

### Tela, threads e tema

| # | Onde | Defeito |
|---|---|---|
| T1 | `ui/SpotifyPanel.kt:267-268` | A fila é apagada e refeita a cada 3 s mesmo sem mudança: perde seleção e a rolagem volta ao topo. |
| T2 | `ui/SpotifyPanel.kt:386-394` | `invokeLater` sem condição de expiração: depois de fechar o projeto ainda atualiza componentes e chama `notify(project)` em projeto descartado. |
| T3 | `ui/SpotifyPanel.kt:428` | `HOVER_BG` é calculado uma vez na carga da classe. Trocar de tema claro para escuro mantém a cor antiga. |
| T4 | `ui/SpotifyPanel.kt:427,295,334` | Verde `#1DB954` como cor de ícone ativo no tema claro: contraste perto de 2,3:1 sobre branco, abaixo de 3:1. |
| T5 | `ui/SpotifyPanel.kt:72-75,64` | Botões são caracteres Unicode (`⏮ ▶ ⏸ ⏭ ⇄ ♡`). Dependem da fonte do sistema e podem virar emoji ou quadrado no Windows e no Linux. |
| T6 | `ui/SpotifyPanel.kt:434` | `isFocusable = false` em todos os botões: sem teclado e sem nome acessível. |
| T7 | `ui/SpotifyPanel.kt:59,344,357`, `api/Models.kt:21-22` | Capa em pixels fixos, sem `JBUI.scale`, e sempre a menor imagem (64 px): borrada em tela de alta densidade. |
| T8 | `ui/SpotifyPanel.kt:177` | `BorderFactory.createTitledBorder` do Swing puro, fora do visual da IDE. |
| T9 | `ui/SpotifyPanel.kt:90` | `savedMap` só cresce. |
| T10 | `settings/SpotifyConfigurable.kt:47` | O link `developer.spotify.com/dashboard` aparece como link mas não abre. |
| T11 | `settings/SpotifyConfigurable.kt:126` | Campo Redirect URI vazio deixa Apply ligado para sempre. |
| T12 | `ui/SpotifyStatusBarWidget.kt:78` | Erro de digitação: "Cique para abrir o player." |
| T13 | `api/SpotifyAuthService.kt:234-244` | Página de retorno sem `viewport`, só com fundo escuro, com emoji no título. |

Conferido e sem defeito: `StatusBar.updateWidget` pode ser chamado de qualquer thread (usa `invokeLaterIfNeeded`); `dispose` do painel e do widget cancelam o poller; nenhum segredo no código nem no histórico do git; descrição e notas já em inglês.

## Decisões

Detalhe em `docs/decisoes.md`.

1. Pontes do Kotlin: `jvmDefault = NO_COMPATIBILITY`. Alternativa recusada: reescrever as fábricas em Java.
2. IDE de compilação: propriedade `platformVersion` baixa o IntelliJ IDEA pedido (CI usa 2026.1, a mais antiga suportada); sem a propriedade continua a IDE local. O ZIP de envio sai do CI.
3. Um poller para a IDE inteira, em serviço de aplicação, no lugar de dois por projeto.
4. Botões do player viram ações da plataforma em `ActionToolbar`, com ícones SVG. Alternativa recusada: manter `JButton` com caracteres.
5. Texto de tela continua em português; descrição, notas e página do Marketplace em inglês.

## Desenho das telas

Três superfícies dentro da IDE e uma página web local. Dentro da IDE vale o visual da plataforma: cores por `JBColor` e `JBUI.CurrentTheme`, medidas por `JBUI.scale`, nada de cor fixa. A regra de alvo de 44 px é de web e vale só para a página de retorno.

Cores próprias (únicas fora do tema):

| Papel | Claro | Escuro |
|---|---|---|
| Ativo (aleatório ligado, favorito) | `#117A37` | `#1DB954` |

Contraste calculado: `#117A37` sobre `#FFFFFF` = 5,4:1. O teste da etapa 3 confere os dois temas contra os fundos `#FFFFFF`, `#F7F8FA`, `#2B2D30` e `#1E1F22`.

Janela Spotify (largura útil de 240 a 600 px):

```
[capa 56] Título em negrito              [favorito]
          Artista em cor secundária
0:00 ━━━━━━━━━━━━━──────────────────────── 3:27
          [anterior] [tocar/pausar] [próxima] [aleatório]
Próximas na fila ─────────────────────────────────
[capa 28] Faixa — Artista
...
[linha de estado: "Sem conexão. Tentando de novo…"]   só em falha
```

- Barra de ações da plataforma, centralizada. Aleatório e favorito são ações de alternância: o estado ligado usa a cor "Ativo".
- Título e artista cortam com reticências e mostram o texto inteiro na dica.
- Em falha de rede a última faixa continua na tela e a linha de estado aparece no rodapé. "Nada tocando" só quando o Spotify responde que não há reprodução.
- Cartão de entrada (sem conta): texto e botão "Abrir configurações", como hoje.

Configurações: mesma forma de hoje, com o link do painel do Spotify clicável (`BrowserLink`), o botão Conectar sempre ligado (clicar de novo recomeça o login) e a mensagem de erro na linha de estado, sem diálogo.

Barra de estado: texto de até 30 caracteres, como hoje.

Página de retorno do login: uma coluna centralizada, `meta viewport`, `color-scheme: light dark` com cores para os dois temas, título sem emoji, texto de 16 px ou mais, sem rolagem lateral de 320 a 1920 px.

Ícones: anterior, tocar, pausar e próxima vêm de `AllIcons.Actions.Play_back`, `Execute`, `Pause`, `Play_forward` (existem na 262). Aleatório e coração não existem na plataforma: três SVG próprios de 16 px (`shuffle`, `heart`, `heartFilled`) com variante `_dark`, em `src/main/resources/icons/`.

## Etapas

Comandos locais por `./gradlew <tarefa>` com `JAVA_HOME` no JDK 21. Verifier e download de IDE só no GitHub Actions.

### Etapa 1: Verifier a zero no CI

Arquivos: `build.gradle.kts`, `gradle.properties`, `.github/workflows/verificar.yml` (novo), `ui/SpotifyStatusBarWidget.kt`, `docs/decisoes.md`.

1. `gradle.properties`: apagar a linha `org.gradle.java.home` (B1).
2. `build.gradle.kts`: `platformVersion` escolhe `intellijIdea(versão)` ou a IDE local (B2); `pluginVerification { ides { ... } }` lendo a versão da propriedade `verifyIde` (B3).
3. Workflow com dois trabalhos, disparado por push na `work/marketplace` e à mão:
   - `build`: JDK 21, `./gradlew test buildPlugin -PplatformVersion=2026.1`, guarda `build/distributions/*.zip` como artefato.
   - `verify`: matriz `2026.1`, `2026.2`, `2026.3` (última correção de cada), `./gradlew verifyPlugin -PplatformVersion=2026.1 -PverifyIde=<versão>`, guarda `build/reports/pluginVerifier` como artefato. Uma IDE por trabalho, para caber no disco do executor.
4. Execução de base: enviar sem a correção e anotar em `docs/decisoes.md` a lista que o Verifier dá (esperado: os 6 + 6 da tabela acima).
5. Correção: `kotlin { compilerOptions { jvmDefault = JvmDefaultMode.NO_COMPATIBILITY } }`, apagar as três sobrescritas de B6 e ligar `failureLevel` para depreciado, experimental, interno, marcado para remoção e problema de compatibilidade.

Pronto quando: `javap -p` nas classes compiladas não lista os seis métodos da tabela; os três trabalhos `verify` passam; cada relatório diz zero uso depreciado e zero experimental; o ZIP aparece como artefato.

### Etapa 2: autenticação, token e rede

Arquivos: `api/SpotifyAuthService.kt`, `api/SpotifyApiClient.kt`, `api/SpotifyUrls.kt`, `api/SpotifyPlayerService.kt` (novo), `settings/SpotifyConfigurable.kt` (só `apply`), testes em `src/test/kotlin`.

Comportamento:

- Refresh token lido do cofre uma vez, fora da thread de tela, e guardado em memória. `isAuthorized()` não toca o cofre (A2).
- A renovação usa trava própria. `logout` e `authorize` nunca esperam rede (A1).
- Falha de rede ou de renovação: espera crescente de 5 s a 60 s, um `warn` na primeira falha e `debug` nas seguintes (A3, R5). `invalid_grant` apaga o token e a tela volta ao cartão de entrada.
- 401 da API descarta o access token e tenta renovar uma vez (A9).
- Trocar o Client ID desconecta (A4).
- Servidor de retorno só em endereço de loopback; outro host dá erro claro (A5). Mensagens escapadas no HTML (A6). Serviço `Disposable` fecha o servidor (A8).
- `SpotifyApiClient` vira serviço de aplicação com um `HttpClient` e uma espera de 429 para todos (R2). As leituras devolvem três casos distintos: dados, nada tocando, falha (R3). Mensagens separadas para sem conta, espera de 429 e sem rede (R4).
- `SpotifyPlayerService` (aplicação): único poller. Ciclo de 1 s enquanto algum painel está visível, de 5 s se só houver widget, parado sem assinante. Guarda o último estado, avisa os assinantes e remove o assinante pelo `Disposable` dele (R1).
- `SpotifyUrls` aceita troca por propriedade de sistema, para o teste apontar para um servidor local.

Pronto quando: testes com `com.sun.net.httpserver` local passam em `./gradlew test`, cobrindo 204, 401 com renovação, 429 com `Retry-After`, erro de conexão, `invalid_grant` e host fora de loopback; um teste abre dois assinantes e conta uma requisição por ciclo; o CI da etapa 1 continua verde.

### Etapa 3: telas e tema

Arquivos: `ui/SpotifyPanel.kt`, `ui/SpotifyStatusBarWidget.kt`, `settings/SpotifyConfigurable.kt`, `api/SpotifyAuthService.kt` (HTML), `src/main/resources/icons/*.svg`, testes.

Comportamento: o descrito em "Desenho das telas", mais:

- Painel e widget assinam o `SpotifyPlayerService`; não têm poller próprio.
- Fila só é refeita quando muda (T1). `invokeLater` com `project.disposed` (T2).
- Realce de linha por `JBUI.CurrentTheme.List.Hover.background` na hora de pintar (T3). Cor "Ativo" por `JBColor` (T4).
- Ações com ícone, dica e nome acessível (T5, T6).
- Capa com `JBUI.scale`, imagem escolhida pelo tamanho na tela, baixada pelo `HttpClient` com tempo limite (T7, R6).
- `IdeBorderFactory` no título da fila (T8). `savedMap` trocado a cada ciclo (T9).
- Link clicável, Apply correto, Conectar sem diálogo (T10, T11, A7). "Clique" (T12). Página de retorno nova (T13).

Prova, só no GitHub Actions:

- Teste numérico de contraste da cor "Ativo" nos dois temas.
- Teste que monta o painel com um estado fixo ("Faixa de teste") e pinta em PNG nas larguras 240, 320 e 480 px com `JBColor.setDark(false)` e `true`; os PNG sobem como artefato. É uma aproximação, não a IDE real. Protótipo primeiro: se o painel não montar fora da IDE em meia etapa, trocar por `BasePlatformTestCase` e, se ainda falhar, registrar como não testado.
- Página de retorno: o teste grava `callback-ok.html` e `callback-erro.html`; um trabalho com Playwright tira fotos em Chromium, Firefox e WebKit de 320 a 1920 px, nos dois esquemas de cor.

Pronto quando: os testes passam, as imagens foram baixadas e lidas, o Verifier continua em zero.

### Etapa 4: material da 1.0.2

Arquivos: `build.gradle.kts`, `src/main/resources/META-INF/plugin.xml`, `src/main/resources/META-INF/pluginIcon.svg` e `pluginIcon_dark.svg` (novos, desenho próprio, sem a marca do Spotify), `docs/marketplace.md`, `docs/envio.md`.

- Versão `1.0.2` só no `build.gradle.kts`; apagar `<version>` do `plugin.xml` (B4).
- `change-notes`: bloco `1.0.2` em inglês na primeira linha, com o que mudou de fato nas etapas 1 a 3. Descrição continua com inglês na primeira linha.
- `docs/marketplace.md`, em inglês: descrição, Getting Started (criar app no Spotify, Redirect URI, Client ID, conectar), notas da versão, links de contato (repositório e issues do GitHub), lista das capturas a fazer (janela no tema claro, no escuro, configurações, barra de estado).
- `docs/envio.md`: baixar o ZIP do artefato do CI, enviar em "Upload Update" na página do plugin, colar os textos, subir as capturas, conferir o resultado do Verifier do Marketplace.

Pronto quando: o `plugin.xml` dentro do ZIP do CI mostra `1.0.2` e as notas em inglês (`unzip -p`); o Verifier continua em zero; nenhum texto dos docs cita número, cliente ou depoimento.

### Etapa 5: fechamento

Arquivos: `README.md`, `docs/decisoes.md`, `docs/plano.md` (pendências), ajustes achados na revisão.

- README: nome do ZIP, build pelo CI, `JAVA_HOME`, cadência de polling nova (B5).
- Revisão de código da branch inteira contra esta lista de defeitos: cada linha marcada como corrigida, com o teste que prova, ou movida para pendências.
- Reler as imagens da etapa 3 e corrigir o que estiver torto.
- Última execução do workflow: testes, ZIP e os três relatórios do Verifier.
- Conferir que nenhum arquivo ou commit tem chave, e-mail, nome completo ou caminho de usuário.

Pronto quando: a última execução está verde; o resumo cita o id da execução e os números de cada relatório; o que não foi testado está escrito como não testado.

## Revisão final

Cada defeito das tabelas acima, conferido no código da branch. "Teste" é o nome do teste em `src/test/kotlin`; "CI" é o workflow `verificar.yml`; "leitura" quer dizer corrigido no código, sem teste automático.

| # | Situação | Prova |
|---|---|---|
| B1 | Corrigido | CI compila sem a linha; build local com `JAVA_HOME` no JDK 21 |
| B2 | Corrigido | CI compila contra a 2026.1; build local contra o PhpStorm 2026.2 |
| B3 | Corrigido | CI, trabalhos `verify` |
| B4 | Corrigido | versão só no `build.gradle.kts`; `plugin.xml` lido de dentro do ZIP do CI |
| B5 | Corrigido | leitura do README |
| B6 | Corrigido | leitura; CI compila sem as sobrescritas |
| A1 | Corrigido | `logout does not wait for a renewal and wins over it` |
| A2 | Corrigido | `vault is read once and never on the ui thread` |
| A3 | Corrigido | `network failure waits before the next read…`, `backoff grows from 5 to 60 seconds`; o nível do log é leitura |
| A4 | Corrigido | `changing the client id disconnects` |
| A5 | Corrigido | `redirect host outside loopback is refused` |
| A6 | Corrigido | `callback page escapes the error from the url` |
| A7 | Corrigido | `connect can be clicked again and nothing changes after the settings close` |
| A8 | Corrigido | `dispose closes the callback server` |
| A9 | Corrigido | `401 renews the access token once`, `401 that persists does not loop` |
| R1 | Corrigido | `two subscribers share one request per cycle`, `widget alone does not ask for the queue`; o painel largar a assinatura ao sumir é leitura |
| R2 | Corrigido | `429 holds every call until Retry-After`; cliente único em `platform creates the services and the panel` |
| R3 | Corrigido | `connection error keeps the last good state`, `nothing playing only when spotify says so` |
| R4 | Corrigido | mensagens conferidas nos testes do 429, do `invalid_grant` e da falha de rede |
| R5 | Corrigido | leitura de `RetryBackoff`: só a primeira falha da série é aviso |
| R6 | Corrigido | `a body that never ends does not hold the thread`, `cover that failed is not asked again on every cycle` |
| R7 | Corrigido | leitura: o ciclo registra a exceção e segue |
| T1 | Corrigido | `queue is rebuilt only when it changes` |
| T2 | Corrigido | leitura: todo `invokeLater` do painel e do widget usa `project.disposed` |
| T3 | Corrigido | leitura: a cor é pedida à plataforma a cada pintura |
| T4 | Corrigido | `icons have enough contrast in both themes` |
| T5 | Corrigido | pinturas do painel no CI. O texto da barra de estado ainda usa caracteres, como previa o plano |
| T6 | Corrigido | `buttons have a name and can be reached by keyboard` |
| T7 | Corrigido | `parsesQueueJson` (escolha da imagem) e pinturas em 1x; alta densidade não testada |
| T8 | Corrigido | pinturas do painel no CI |
| T9 | Corrigido | leitura: o mapa é trocado a cada consulta |
| T10 | Corrigido | leitura: `BrowserLink`; o clique não foi testado |
| T11 | Corrigido | `empty redirect uri goes back to the default and leaves nothing to apply` |
| T12 | Corrigido | leitura |
| T13 | Corrigido | fotos no CI em três navegadores, de 320 a 1920 px, nos dois temas |

Corrigidos nesta revisão, fora das tabelas:

- Favorito nas rotas `/me/library` do Spotify. Teste: `favorites use the library routes with uris`.
- "Fila vazia" na cor secundária do plugin, acima de 4,5:1.
- Build contra IDE instalada com Kotlin mais novo que o do projeto.
- Descrição do Marketplace e README: exigem Spotify Premium.

Corrigidos depois da revisão independente:

- Cofre bloqueado ou com acesso negado ao abrir a IDE virava "sem conta" até reiniciar. Testes: `locked vault is read again until it opens`, `login while the vault is locked wins over the next read`, `logout during a repeated vault read does not bring the account back`, `invalid_grant with a locked vault keeps the token another ide stored`.
- Resposta antiga da consulta desfazia na tela um favorito recém-mudado. Teste: `favorite changed during the query is not undone by its answer`.
- README com as pinturas atuais do painel; workflow também na `main`.

## Não testável pelo time

- Login real, reprodução, fila e favorito com conta Spotify Premium, inclusive as rotas `/me/library` com um Client ID antigo.
- Dentro da IDE real: aparência e troca dos temas claro e escuro, foco por Tab, tela de alta densidade, painel ao aparecer e sumir. `docs/envio.md` leva uma lista de conferência de dois minutos para o dono.
- Capturas de tela da página do Marketplace: precisam da conta do dono.

## Pendências

Fora do pedido ou decisão do dono:

- O ícone da janela lateral (`icons/spotify.svg`) imita o logotipo do Spotify e o nome do plugin usa a marca. As regras do Marketplace proíbem marca de terceiro sem autorização.
- `docs/screenshot.png` mostra a tela antiga e o nome de outro projeto. Nada mais usa a imagem; apagar é decisão do dono.
- Interface só em português para um público internacional. Traduzir pede um arquivo de mensagens.
- O login copia a URL para a área de transferência sem perguntar. Comportamento existente e avisado na tela.
- Episódio de podcast aparece sem artista e sem capa (`Models.kt`).
- Nome do ZIP e da pasta do plugin é `edsuuu` (`settings.gradle.kts`).
- Erro 5xx da API não aciona a espera crescente: o ciclo continua em 1 s, como era.
- Se as configurações forem fechadas durante o login e o tempo se esgotar, não há aviso.
- Favoritar uma faixa da fila só pelo mouse; a faixa atual tem botão com teclado.
- O sétimo uso depreciado que o Marketplace contou em 2026.1.5 e 2026.2.2 não foi identificado pelo nome; com a correção o Verifier dá zero nas duas.
- Ações registradas no `plugin.xml` para atalho de teclado. Não pedido.
- Assinatura do plugin não configurada.
- Com as configurações abertas enquanto o cofre destrava, a linha de estado continua em "Não conectado." até reabrir a tela. O painel e a barra de estado se atualizam sozinhos.
- Alguns erros do cofre (no Mac, os que não são acesso negado nem senha recusada) a plataforma registra no log dela e devolve como cofre vazio. O plugin não tem como distinguir e só lê de novo ao reiniciar.
