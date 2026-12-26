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
