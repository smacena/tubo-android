# Chave de assinatura do Tubo

`tubo.jks` é a chave que assina todos os APKs (alias `tubo`). Sem ela, uma versão nova
não instala por cima da antiga.

- A **senha não fica aqui**: está no segredo `TUBO_KEYSTORE_PASSWORD` do GitHub e no
  arquivo `segredos-tubo.txt` guardado pelo dono.
- O GitHub Actions não usa este arquivo: usa o segredo `TUBO_KEYSTORE_BASE64`.
- Impressão digital (SHA-256) do certificado:
  `5F:F2:2F:D9:27:6F:1D:19:5F:77:9E:1D:3F:D0:1F:10:D6:01:2F:B2:62:80:F1:9B:17:A8:9A:58:23:9A:3E:28`
- Mantenha este repositório **privado**.
