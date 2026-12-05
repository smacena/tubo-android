# Regras do dono do projeto (Tubo)

Estas regras valem para qualquer sessão que trabalhe neste repositório.

## Antes de mudar qualquer coisa
- **Não fazer mudanças que não foram pedidas** sem perguntar antes, mesmo que pareçam
  melhorias (visual, comportamento, textos).
- **Problemas notados durante o trabalho** (ex.: algo em inglês, um bug à parte): avisar e
  perguntar **antes de compilar**, para o dono decidir se entram no mesmo pacote. Juntar
  tudo numa versão só, para não gerar pacotes à toa (economiza minutos do GitHub Actions).
- Quando o dono pedir para "enumerar" ou "não implementar ainda", só descrever/mostrar.

## Aba "novidades"
- Manter o funcionamento atual: atualiza se passaram 30 min e mostra os vídeos em ordem
  de data. **Não** colocar algoritmo de recomendação, aviso de "vídeos novos ↑" nem
  marcador "desde a última visita" (ideias recusadas pelo dono).
- Isso não impede mudanças futuras na aba: se o dono pedir, pode mexer.

## Commits e versões
- Autor dos commits: `smacena <smacena@users.noreply.github.com>` (endereço privado do
  GitHub). Não usar o Gmail do dono. Não colocar linhas "Co-Authored-By" nem link de sessão.
- Cada envio para `main` gera uma versão (GitHub Actions) publicada também no repositório
  público `smacena/tubo-versoes`, de onde os apps se atualizam sozinhos.
- Mudanças só de documentação: usar `[skip ci]` na mensagem para não gerar versão.
- A cada versão nova, atualizar o histórico em
  `app/src/main/java/com/tubo/android/ui/components/WhatsNew.kt`: nova entrada com
  `version = null` no topo e trocar o `null` da anterior pelo número que ela recebeu.
- Texto da entrada: "Melhorias de performance" (sem listar as mudanças) só quando a versão
  corrige um bug ou erro que impedia o app de funcionar. As demais mudanças (funcionalidade
  nova, ajustes, correções menores como a da tela cheia) são descritas na janelinha.
- A janelinha mostra só as mudanças que o dono pediu; mudanças nestas regras não aparecem nela.

## Comunicação
- Responder em português, de forma simples (o dono não é programador).
- Avisar quando terminar.

## Versão Linux (branch `linux`)
- A versão para Ubuntu 22.04 fica na branch `linux`, separada do Android. Mexer nela não
  gera versão do Android (o CI só roda na `main`).
- **Prioridade é sempre o Android.** Todo pedido de mudança vale primeiro para o Android
  (branch `main`). Para o Linux, só anotar na fila abaixo; aplicar na `linux` somente
  quando o dono pedir.
- A primeira versão do Linux só sai **completa**: tudo o que o Tubo tem no Android na hora
  de começar, sem entregar por partes (o dono não quer testar versão por versão).

- Instalação: pacote `.deb` para Ubuntu 22.04, gerado pelo GitHub e publicado na área de
  versões, separado das do Android.
- O que não existe no computador ganha o equivalente do Linux (ex.: janelinha flutuante no
  lugar do picture-in-picture, teclas de mídia no lugar dos botões do fone). Fica de fora o
  que não faz sentido lá (dica de bateria por marca) e o envio para o Lumia (dono dispensou).

### Fila do Linux (mudanças do Android a levar para a `linux`)
- (vazia)

## Lista de pendências (pedidas pelo dono, ainda não feitas)
- (nenhuma)
