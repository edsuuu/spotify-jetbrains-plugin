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
