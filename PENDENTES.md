# Pendências (pedidos para implementar no futuro)

Itens pedidos pelo dono do app. **Só implementar quando ele pedir** uma atualização futura.

## ~~Janela de "novidades da versão"~~ (feito na 0.1.28)

- Ao abrir o app numa versão nova (depois de atualizar), mostrar **uma única vez** uma
  janelinha com as alterações feitas naquela versão, como alguns apps fazem.
- Não mostrar de novo depois de fechada, nem na primeira instalação sem novidades a contar.
- Ideia de como fazer: guardar no app a última versão já vista (versionCode); se a atual
  for maior, mostrar o texto da versão (pode vir de um arquivo no próprio app ou das notas
  da release no GitHub) e então salvar a versão atual como vista.
