# Regras do dono do projeto (Tubo)

Estas regras valem para qualquer sessão que trabalhe neste repositório.

## Antes de mudar qualquer coisa
- **Não fazer mudanças que não foram pedidas** sem perguntar antes, mesmo que pareçam
  melhorias (visual, comportamento, textos).
- **Problemas notados durante o trabalho** (ex.: algo em inglês, um bug à parte): avisar e
  perguntar **antes de compilar**, para o dono decidir se entram no mesmo pacote. Juntar
  tudo numa versão só, para não gerar pacotes à toa (economiza minutos do GitHub Actions).
- Quando o dono pedir para "enumerar" ou "não implementar ainda", só descrever/mostrar.

## Não mexer
- **Aba "novidades"**: manter como está (atualiza se passaram 30 min; ordem por data;
  sem algoritmo de recomendação nem mudanças de rolagem/aviso de vídeos novos).

## Commits e versões
- Autor dos commits: `smacena <smacena@users.noreply.github.com>` (endereço privado do
  GitHub). Não usar o Gmail do dono. Não colocar linhas "Co-Authored-By" nem link de sessão.
- Cada envio para `main` gera uma versão (GitHub Actions) publicada também no repositório
  público `smacena/tubo-versoes`, de onde os apps se atualizam sozinhos.
- Mudanças só de documentação: usar `[skip ci]` na mensagem para não gerar versão.
- A cada versão nova, atualizar o histórico em
  `app/src/main/java/com/tubo/android/ui/components/WhatsNew.kt`: nova entrada com
  `version = null` no topo e trocar o `null` da anterior pelo número que ela recebeu.

## Comunicação
- Responder em português, de forma simples (o dono não é programador).
- Avisar quando terminar.
