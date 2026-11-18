# Tubo

App de YouTube para Android, de uso pessoal: sem anúncios, sem conta Google, sem rastreamento
e sem depender de computador. Visual inspirado no Windows Phone (Metro).

> Instalado por arquivo APK, já que não vai para a Play Store.
> Licença GPLv3, a mesma do NewPipeExtractor, do qual o app depende.

## O que já funciona

## Etapa 1

- **Busca** de vídeos, canais e playlists, com sugestões e abas que deslizam (Pivot)
- **Abrir links do YouTube** de outros apps, pelo "Compartilhar" ou tocando no link; também dá para colar um link na busca
- **Página do vídeo**: player, título, canal, descrição (com links e tempos clicáveis), relacionados e comentários
- **Player** (Media3/ExoPlayer) que junta vídeo e áudio separados, até 1080p
- **Segundo plano e tela desligada**, com controles na notificação, nos fones e na tela de bloqueio
- **Janela flutuante** (picture-in-picture): abre sozinha ao sair do app com um vídeo tocando, ou pelo botão "janela"
- **Qualidade**: escolha manual e padrão separado para Wi-Fi e dados móveis
- **Velocidade** de 0,25x a 3x
- **Legendas** do vídeo (incluindo as automáticas)
- **Tela cheia** em paisagem
- **Miniplayer** no rodapé ao navegar enquanto toca
- **Ajustes**: qualidade, janela flutuante automática, tema escuro/claro e cor de destaque

## Etapa 2

- **Inscrições sem conta**, salvas no celular (botão "inscrever-se" no canal e no vídeo)
- **Novidades**: feed cronológico só com os canais inscritos, sem algoritmo (puxe para atualizar)
- **SponsorBlock**: pula patrocínio, autopromoção e pedido de inscrição (categorias nos ajustes)
- **Sem Shorts**: esconde Shorts em todo o app (pode desligar nos ajustes)
- **Retomar de onde parou**, com barrinha de progresso nas miniaturas

## Etapa 3

- **Grupos de inscrições** (toque e segure num canal), cada um com seu feed em novidades
- **Assistir depois** e **playlists locais** (toque e segure num vídeo, ou "depois"/"salvar" na página do vídeo)
- **Histórico** local, com opção de pausar ou apagar
- **Importar inscrições** do Google Takeout (`subscriptions.csv`) ou colando uma lista de canais
- **Backup e restauração** de tudo num arquivo (ajustes → dados)

## Etapa 4

- **DeArrow**: títulos e miniaturas da comunidade no lugar dos caça-cliques (dá para desligar)
- **Capítulos**: lista para pular direto ao trecho
- **Modo podcast**: só áudio, timer para dormir, e o fone pula ±30 s
- **Velocidade por canal**: cada canal lembra a velocidade usada
- **Notas com tempo** na aba "notas" do vídeo; todas reunidas na biblioteca
- **Limite diário**: avisa ou bloqueia (escolha nos ajustes)
- **Filtros no feed**: palavras, duração mínima e silenciar canal por um tempo (toque e segure no canal)

## Etapa 5

- **Downloads** de vídeo (até 1080p, MP4) ou só áudio, para assistir sem internet; toca do celular automaticamente
- **Legendas traduzidas** para português quando o vídeo não tem
- **Aviso de atualização**: o app confere o GitHub uma vez por dia e instala a versão nova
  (repositório público, ou chave de leitura nos ajustes se for privado)

## Etapa 6: visual Metro

- Transição "turnstile" entre telas (giram pela borda esquerda, ao contrário ao voltar)
- Blocos coloridos (Live Tiles) com contadores na biblioteca
- Inclinação ao tocar ("tilt") nos blocos, botões e listas
- Títulos do Pivot deslizam até a aba selecionada

## Etapa 7: integração com o Tubo do Lumia

Pela rede Wi-Fi, sem servidor (o Tubo precisa estar aberto no Lumia):

- **Mandar para o Lumia**: botão "Lumia" na página do vídeo; abre lá no mesmo ponto
- **Sincronizar inscrições**: ajustes → lumia; junta os canais dos dois aparelhos sem apagar nada

Protocolo: descoberta por UDP 47823 ("TUBO?" / "TUBO! nome") e pedidos JSON por TCP 47824
(`abrir`, `inscricoes`, `inscrever`). O lado do Lumia fica em `lumia-app/Tubo/Servicos/Ponte.cs`.

## Transmitir para a TV

- **Chromecast / Google TV**: até 1080p. O celular serve de ponte na rede Wi-Fi (junta vídeo e áudio num manifesto DASH)
- **Smart TV (DLNA)**: arquivo único. Usa o download se houver; senão a versão com áudio junto do YouTube (geralmente 360p)
- Barra de controle no rodapé (tocar/pausar, avançar, parar); ao parar, continua no celular

As próximas etapas estão na especificação.

> **Links do YouTube no Android 12 ou mais novo:** o "Compartilhar → Tubo" funciona direto. Para
> os links abrirem no Tubo ao serem tocados, ative uma vez em **Informações do app → Tubo → Abrir
> por padrão → Adicionar links** e marque os endereços do YouTube.

## Como conseguir o APK

O GitHub Actions compila sozinho a cada envio para a branch `main`:

- **Releases** do repositório: cada versão (`v0.1.N`) traz o APK pronto para baixar no celular
- **Actions → execução → Artifacts**: o APK de cada execução, incluindo as de pull requests

### Chave de assinatura (fazer uma vez)

O Android só instala uma versão nova por cima da antiga se as duas tiverem a mesma assinatura.
Sem a chave configurada, o APK é assinado com uma chave de debug que muda a cada compilação, e
aí seria preciso desinstalar o app (perdendo os dados) para cada atualização.

1. Gere uma chave (num computador com Java ou no Termux), usando a mesma senha para tudo:

   ```bash
   keytool -genkeypair -keystore tubo.jks -storetype PKCS12 -alias tubo -keyalg RSA -keysize 4096 -validity 36500
   ```

2. Converta para texto:

   ```bash
   base64 -w0 tubo.jks > tubo.jks.txt
   ```

3. No GitHub: **Settings → Secrets and variables → Actions → New repository secret**, crie:

   | Segredo | Valor |
   |---|---|
   | `TUBO_KEYSTORE_BASE64` | conteúdo de `tubo.jks.txt` |
   | `TUBO_KEYSTORE_PASSWORD` | a senha |

Sem esses segredos, o Actions ainda compila (o APK fica nos *Artifacts*), mas não publica em *Releases*.

Guarde o `tubo.jks` em lugar seguro. Se ele se perder, a próxima versão não poderá ser
instalada por cima da atual.

## Atualização automática

O app confere a cada 12 h se há versão nova e se instala sozinho. As versões ficam
também no repositório **público** `smacena/tubo-versoes` (só os APKs, sem código nem
chave), publicadas pelo GitHub Actions com o segredo `TUBO_VERSOES_TOKEN`. Assim os
apps de quem não tem acesso ao código também se atualizam.

## Quando o YouTube mudar algo

Em geral o NewPipeExtractor é consertado em poucos dias. Para atualizar, troque a versão em
`gradle/libs.versions.toml`:

```toml
newpipeExtractor = "v0.27.1"
```

e envie para a `main`. O GitHub gera um APK novo.

## Estrutura

```
app/src/main/java/com/tubo/android/
├── TuboApp.kt              inicializa NewPipeExtractor e carregador de imagens
├── MainActivity.kt         links recebidos, janela flutuante, tela cheia
├── net/                    HTTP (OkHttp) e o "downloader" do extractor
├── data/                   YouTubeRepository (busca, vídeo, canal, playlist,
│                           comentários), ajustes, modelos e leitura de links
├── player/                 PlaybackService (segundo plano), escolha dos streams,
│                           geração de manifestos DASH, conexão com a interface
└── ui/                     Compose: tema Metro, navegação, telas e componentes
```

Como o player funciona: o `MediaResolver` escolhe o melhor vídeo (prioriza H.264, até a
qualidade pedida) e o melhor áudio original. Para cada stream, gera no celular um manifesto
DASH, do mesmo jeito que o NewPipe faz. O `TuboMediaSourceFactory` junta tudo (vídeo, áudio e
legendas) num único item para o ExoPlayer. As requisições ao `googlevideo.com` passam pelo
`YoutubeStreamInterceptor`, que imita o que o NewPipe envia.

## Versões

Kotlin 2.4 · AGP 9.5 · Gradle 9.9 · compileSdk 37 · minSdk 26 (Android 8.0) ·
Compose BOM 2026.09 · Media3 1.11 · NewPipeExtractor v0.27.1
