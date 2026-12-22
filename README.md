# StonedgeLink

> App Android nativa que mede, em tempo real, o tráfego dos dados móveis e do hotspot de um telemóvel usado como modem da casa, incluindo o tráfego que o Android acelera por BPF e que os medidores habituais não veem.

**English summary:** StonedgeLink is a small native Android app (plain Java, no Gradle, no third-party libraries, about 62 KB) that shows mobile data throughput in the status bar and logs mobile, per-app and hotspot usage. It reads the tethering service's BPF offload counters (through the `DUMP` permission, granted once over ADB, no root) so that hotspot traffic is measured live instead of in 5-second bursts. Built and tested on a Redmi Note 11 Pro 5G running Android 13.

## Porquê

O telemóvel é a ligação à internet da casa: os dados móveis saem pelo hotspot Wi-Fi e pela ancoragem USB para o PC, a televisão e o projetor. Com esse uso, três perguntas passaram a ser diárias:

- quanto está a entrar pela rede móvel neste segundo, e quanto disso vai para o hotspot;
- quem gastou os dados (que app, ou os clientes do hotspot), por dia e por ciclo de faturação;
- se a ligação está em 5G ou 4G e quanto da capacidade estimada está a ser usado.

Dias antes de a app existir, uma investigação por ADB mostrou dezenas de GB a passar pelo hotspot durante a noite sem que nada no telemóvel o tornasse visível (o caso está contado no repositório android-hotspot-toolkit, ver [Projetos relacionados](#projetos-relacionados)). O objetivo foi trocar o indicador de velocidade do sistema e uma app de consumo de dados de terceiros por um único medidor que respondesse às três perguntas.

## O que faz

- **Velocidade na barra de estado.** Um serviço em primeiro plano publica uma notificação permanente cujo ícone é desenhado a cada atualização com a taxa de download móvel (número e unidade). O texto da notificação mostra download, upload, tipo de ligação, taxa do hotspot e total móvel do dia.
- **Página "Ao vivo".** Tipo de ligação (5G NSA, 5G SA, 4G+, 4G, 3G, 2G), operadora, roaming, barras de sinal, RSRP, RSRQ e SINR por tecnologia, largura dos canais agregados em MHz, mostrador com o download móvel face à capacidade estimada pelo Android, upload, hotspot nos dois sentidos, gráfico dos últimos 240 pontos, totais do dia e gráfico das últimas 24 horas por minuto.
- **Capacidade contra utilização.** Barras que comparam o uso atual com a estimativa de largura de banda que o Android dá para a ligação móvel, e com os picos medidos pela própria app em 24 horas e em 30 dias. A referência do mostrador é o maior dos dois valores, porque a estimativa do Android costuma ser conservadora (no telemóvel de teste indicava 15,6 Mbit/s numa ligação onde a app mediu picos de 213 Mbit/s).
- **Página "Consumos".** Histórico de dados móveis ou Wi-Fi, diário (31 dias) ou mensal (6 ciclos, com dia de início do ciclo configurável entre 1 e 28). Ao tocar numa barra aparece o consumo por app desse período (até 80 linhas), com o hotspot, as apps desinstaladas e os UID de sistema identificados à parte.
- **Dados anteriores à instalação.** Os consumos vêm do registo interno do Android (`NetworkStatsManager`), por isso o histórico existe desde antes de a app ser instalada. A app procura por bissecção o primeiro dia com dados.
- **Página "Hotspot".** Taxa para os clientes e dos clientes, por interface de partilha (Wi-Fi, USB, Bluetooth, Ethernet), com a parte acelerada por BPF em linha separada; lista de clientes ligados com IP, MAC e número de fluxos ativos no último minuto; totais do dia e do ciclo; barras dos últimos 31 dias.
- **Registo próprio.** Uma base SQLite guarda uma linha por minuto (bytes móveis, bytes do hotspot, picos de taxa e tipo de rede) durante 120 dias.
- **Arranque automático.** Um recetor (`BootReceiver`) está registado para lançar o serviço quando o telemóvel arranca e depois de cada atualização da app. O arranque depois de reiniciar o telemóvel está por testar (ver [Estado e limitações](#estado-e-limitações)).
- **Definições.** Intervalo de atualização de 0,5 s, 1 s, 2 s ou 5 s; unidades em Mbit/s ou MB/s; atalho para tirar a app da otimização de bateria.

## Como funciona

```mermaid
flowchart LR
    TS[TrafficStats<br/>contadores do sistema] --> S[Sampler]
    TD[Serviço tethering<br/>dump --short<br/>contadores BPF] --> S
    R[Radio<br/>TelephonyCallback<br/>ConnectivityManager] --> UI
    S --> MS[MeterService<br/>notificação com ícone desenhado]
    S --> DB[(LogDb<br/>SQLite por minuto)]
    S --> UI[MainActivity<br/>3 páginas]
    NS[NetworkStatsManager<br/>registo do Android] --> UI
    DB --> UI
```

**Amostragem.** O `MeterService` corre um ciclo numa thread própria. Em cada passo o `Sampler` lê três fontes e calcula diferenças:

1. o contador móvel do sistema (`TrafficStats.getMobileRxBytes` e `getMobileTxBytes`);
2. os contadores de cada interface de partilha (`TrafficStats.getTxBytes(iface)` e `getRxBytes(iface)`);
3. os contadores BPF do hotspot, lidos do serviço `tethering`.

**O problema do tráfego acelerado.** Com a aceleração BPF ligada, os pacotes entre a rede móvel e os clientes do hotspot são encaminhados no kernel e não passam pelos contadores normais. O sistema só soma esse tráfego ao contador móvel de 5 em 5 segundos. Um medidor que leia apenas o `TrafficStats` vê o tráfego do hotspot chegar em blocos, com segundos a zero e depois um pico. No telemóvel de teste, o `dumpsys tethering` mostrava exatamente esta configuração: aceleração por hardware desligada, aceleração BPF ligada e intervalo de sondagem de 5000 ms.

**A solução.** O dump do serviço `tethering` tem duas secções: "Forwarding stats" (o que o sistema já contabilizou) e "BPF stats" (o mapa vivo). A classe `TetherBpf` obtém o binder do serviço por reflexão em `android.os.ServiceManager`, pede o dump com o argumento `--short` através de um pipe, com tempo limite de 1,5 s, e soma os bytes das duas secções. O `Sampler` faz então:

```
móvel   = (variação do contador do sistema - variação já contabilizada) + variação do mapa vivo
hotspot = variação das interfaces de partilha + variação do mapa vivo
```

O primeiro termo é a parte não acelerada. O sistema soma cada bloco de 5 segundos ao contador móvel ligeiramente depois de o declarar contabilizado, e nesse intervalo o primeiro termo fica negativo. O valor negativo é guardado como défice e descontado nas amostras seguintes, mas só à parte não acelerada, para a parte viva nunca cair a zero. O contador móvel é lido antes do dump, pela mesma razão.

**Interfaces de partilha.** A lista vem das linhas `TetheredState` do mesmo dump. Sem a permissão `DUMP`, a app recorre a uma lista de nomes habituais (`wlan1`, `rndis0`, `swlan0`, `ap0` e outros), mede só a parte não acelerada e avisa no ecrã que os contadores BPF estão indisponíveis.

**Clientes.** O mesmo dump lista os clientes (IP e MAC) e as regras de encaminhamento IPv4 com a idade de cada fluxo. A app conta, por cliente com IP privado, os fluxos usados há menos de 60 segundos. Esta parte só é processada com a app aberta. Não há bytes por cliente: sem root o Android não os expõe.

**Tipo de ligação.** A classe `Radio` regista um `TelephonyCallback` (informação de apresentação, estado do serviço, força do sinal, estado dos dados) e três `NetworkCallback`. O 5G não autónomo é detetado pelo tipo de substituição `NR_NSA`, porque nesse modo o tipo de rede base continua a ser LTE. A capacidade estimada vem de `NetworkCapabilities.getLinkDownstreamBandwidthKbps` e `getLinkUpstreamBandwidthKbps`.

**Consumos.** A classe `UsageRepo` usa `querySummaryForDevice`, `querySummary` e `queryDetailsForUid` do `NetworkStatsManager`. O total do hotspot é o do UID reservado para ancoragem (`UID_TETHERING`). No Android 13, `queryDetailsForUid` só devolve blocos de 2 horas já fechados, o que deixava o total de hoje a zero; os totais do dia e do ciclo passaram a vir de `querySummary`, filtrado por UID, que inclui o bloco em curso.

**Interface.** Não há XML de layouts nem bibliotecas de gráficos. A `MainActivity` constrói as vistas em código e a classe `Views` desenha em `Canvas` o mostrador, os gráficos, as barras e o indicador de sinal. O ícone da barra de estado é um bitmap gerado por `IconRenderer` (o sistema só usa o canal alfa).

**Poupança de bateria.** Com o ecrã desligado, o intervalo passa para 15 s e a notificação deixa de ser atualizada. O registo por minuto continua.

## Hardware e requisitos

| | |
|---|---|
| Telemóvel de desenvolvimento e teste | Redmi Note 11 Pro 5G (modelo 2201116SG, nome de código `veux`), Android 13, HyperOS 1.0 |
| Android mínimo | 12 (API 31) |
| Android alvo | 14 (API 34) |
| Root | Não é necessário |
| ADB | Necessário uma vez, para conceder a permissão `DUMP` |
| Para compilar | Windows com Git Bash, Android SDK (build-tools 36.1.0 e plataforma android-36), JDK 21 |

A app não foi testada noutros telemóveis nem noutras versões de Android.

## Instalação

### Compilar

O `build.sh` compila sem Gradle, com as ferramentas do SDK encadeadas:

1. `aapt2 compile` e `aapt2 link`: recursos, manifesto e `R.java` (API mínima 31, alvo 34);
2. `javac --release 17`, só com o `android.jar` da plataforma no classpath;
3. `d8 --release --min-api 31`: bytecode para `classes.dex`;
4. `aapt add` e `zipalign`: junta o dex ao APK e alinha;
5. `apksigner sign` e `apksigner verify`.

```bash
# Git Bash
export ANDROID_HOME="/c/caminho/para/Android/Sdk"
export JAVA_HOME="/c/caminho/para/jdk-21"
export KS_PASS="<PALAVRA_PASSE_DO_KEYSTORE>"
bash build.sh 7        # o argumento é o versionCode; a versão fica 1.0.7
```

O `build.sh` não tem caminhos pessoais nem palavras-passe. Lê tudo de variáveis de ambiente:

| Variável | Para quê | Por omissão |
|---|---|---|
| `ANDROID_HOME` ou `ANDROID_SDK_ROOT` | pasta do Android SDK | obrigatória |
| `JAVA_HOME` | pasta do JDK | o `java`, o `javac` e o `keytool` do PATH |
| `KS_PASS` | palavra-passe do keystore e da chave de assinatura | obrigatória, 6 caracteres ou mais |
| `KEYSTORE` | ficheiro do keystore | `~/.android/stonedgelink.jks` |
| `OUT` | pasta de saída, em caminho absoluto | `build/` na pasta do projeto |

Os caminhos podem vir no formato do Git Bash (`/c/...`) ou no do Windows (`C:\...`).

O APK fica em `build/StonedgeLink.apk`. Se o keystore ainda não existir, o script cria-o com a palavra-passe de `KS_PASS`. Por omissão o keystore fica fora da pasta do projeto, e o `.gitignore` exclui os keystores, os APK e a pasta `build/`. Para atualizar a app no telemóvel, o APK tem de ser assinado sempre com a mesma chave.

Se faltar `ANDROID_HOME` ou `KS_PASS`, ou se `JAVA_HOME` apontar para uma pasta sem JDK, o script pára com uma mensagem de erro. O caminho da pasta do projeto não pode ter espaços: o `javac` falha ao ler a lista de ficheiros.

### Instalar e autorizar

```bash
adb install -r --no-incremental build/StonedgeLink.apk

P=com.stonedge.link
adb shell pm grant $P android.permission.READ_PHONE_STATE
adb shell pm grant $P android.permission.POST_NOTIFICATIONS
adb shell pm grant $P android.permission.DUMP
adb shell appops set $P GET_USAGE_STATS allow
adb shell appops set $P RUN_IN_BACKGROUND allow
adb shell appops set $P RUN_ANY_IN_BACKGROUND allow
adb shell dumpsys deviceidle whitelist +$P
adb shell cmd appops set $P 10008 allow      # só Xiaomi: arranque automático do HyperOS
```

Notas para telemóveis Xiaomi:

- a opção "Instalar via USB" tem de estar ligada nas Opções de programador. Na primeira instalação o telemóvel mostra um aviso com contagem de 10 segundos; sem toque, a instalação é recusada com `INSTALL_FAILED_USER_RESTRICTED`. As atualizações seguintes não voltaram a mostrá-lo;
- sem o arranque automático (operação `10008`), o HyperOS impediu a app de se relançar depois de uma atualização. O regresso do serviço depois de reiniciar o telemóvel está por testar: o telemóvel de teste é a ligação da casa e não foi reiniciado;
- para ficar só com este medidor na barra, desligar o indicador de velocidade do sistema: `adb shell settings put system status_bar_show_network_speed 0` (repõe-se com `1`).

Sem ADB a app funciona à mesma, com menos precisão no hotspot: as permissões de telefone e de notificações são pedidas no ecrã, e o acesso a dados de utilização é dado nas definições do Android (a página "Ao vivo" tem um atalho).

## Utilização

- Abrir a app uma vez para arrancar o serviço. A taxa aparece na barra de estado.
- **Ao vivo**: estado da ligação, mostrador, gráfico e totais do dia. No fundo da página ficam o intervalo de atualização, as unidades e o estado da otimização de bateria.
- **Consumos**: escolher dados móveis ou Wi-Fi, diário ou mensal, e tocar numa barra para ver as apps desse período.
- **Hotspot**: taxas por interface, clientes ligados e histórico de 31 dias.

Para ver o registo de depuração do amostrador:

```bash
adb shell setprop log.tag.SLINK DEBUG
adb logcat -s SLINK
```

## Estrutura do repositório

```
stonedgelink/
├── .gitattributes               fins de linha por tipo de ficheiro
├── .gitignore                   keystores, APK e pastas de compilação
├── AndroidManifest.xml          permissões, atividade, serviço e recetor de arranque
├── LICENSE                      licença MIT
├── README.md                    este ficheiro
├── build.sh                     compilação sem Gradle (aapt2, javac, d8, zipalign, apksigner)
├── java/com/stonedge/link/
│   ├── MainActivity.java        as três páginas, construídas em código
│   ├── MeterService.java        serviço em primeiro plano e notificação
│   ├── Sampler.java             leitura dos contadores e cálculo das taxas
│   ├── TetherBpf.java           dump do serviço tethering: contadores BPF, interfaces e clientes
│   ├── UsageRepo.java           consultas ao NetworkStatsManager (aparelho, UID, por app)
│   ├── Radio.java               tipo de rede, sinal, canais e capacidade estimada
│   ├── LogDb.java               registo SQLite por minuto, 120 dias
│   ├── Views.java               mostrador, gráfico, barras, medidor e sinal em Canvas
│   ├── Hud.java                 paleta, tipos de letra e fundos
│   ├── IconRenderer.java        ícone da barra de estado com a taxa
│   ├── Period.java              limites de dias e de ciclos mensais
│   ├── Prefs.java               intervalo, unidades e dia de início do ciclo
│   ├── Fmt.java                 formatação em pt-PT, unidades de base 1000
│   └── BootReceiver.java        arranque com o telemóvel e após atualização
└── res/
    ├── drawable/
    │   ├── ic_launcher_bg.xml   fundo do ícone da app
    │   ├── ic_launcher_fg.xml   desenho do ícone da app
    │   └── ic_stat.xml          ícone inicial da notificação
    ├── mipmap-anydpi-v26/
    │   └── ic_launcher.xml      ícone adaptativo
    └── values/
        └── themes.xml           tema e cores de base
```

## Objetivos e decisões

**O que se queria.** Uma app pequena e própria, com a taxa de download móvel sempre visível, consumos por app com histórico anterior à instalação, medição do hotspot, comparação entre uso e capacidade, tipo de ligação e atualização rápida.

**Sem Gradle.** O projeto são 14 classes e nenhum recurso de layout. Compilar com as ferramentas do SDK diretamente dispensa o Gradle, o Android Studio e qualquer dependência, e a compilação completa demora segundos. O APK fica com cerca de 62 KB.

**Sem bibliotecas.** Só APIs da plataforma. Os gráficos são desenhados à mão em `Canvas`.

**Ler o dump em vez de pedir root.** Os contadores BPF vivem em mapas do kernel que uma app normal não lê. O serviço `tethering` imprime-os no seu dump, e a permissão `DUMP` pode ser concedida a uma app por ADB. É uma dependência frágil (texto sem formato garantido), mas dispensa root e desbloqueio do bootloader.

**O que mudou pelo caminho.**

- A primeira versão procurava as interfaces de partilha com `java.net.NetworkInterface`. No telemóvel de teste essa enumeração falhava e a lista ficava vazia. A versão atual usa o dump `--short`, que traz na mesma leitura os contadores, as interfaces em `TetheredState` e os clientes.
- O primeiro cálculo corrigia os contadores absolutos. Foi substituído, ainda antes da primeira instalação, pelo cálculo por diferenças com défice, que absorve o atraso com que o sistema contabiliza cada bloco de 5 segundos.
- Num teste pelo Wi-Fi do hotspot, uma amostra a meio da transferência saiu a zero: o défice estava a ser descontado ao total. Desde a 1.0.5 desconta-se só à parte não acelerada.
- O total de hoje do hotspot aparecia a zero, pela razão descrita em "Consumos". Corrigido na 1.0.6.
- O processamento da lista de clientes em todas as amostras custava CPU sem necessidade. Desde a 1.0.7 só corre com a app aberta: o tempo de CPU do serviço em 60 segundos, com a app fechada e o ecrã ligado, desceu de 1,18 s para 0,85 s (cerca de 1,4 % de um núcleo).

**Verificação.** No dia da instalação fizeram-se dois testes contra os contadores do kernel (`/proc/net/dev`), lidos antes e depois de cada transferência:

| Teste | Kernel | App |
|---|---|---|
| 50 MB num PC ligado por ancoragem USB (janela de 11 s) | interface móvel: 55,9 MB recebidos; interfaces de partilha: 59,2 MB enviados | móvel 57,9 MB (103,5 %); hotspot 57,9 MB (97,8 %) |
| 30 MB noutro computador, pelo Wi-Fi do hotspot | interface móvel: 30,76 MB recebidos; `wlan1`: 30,70 MB enviados | móvel 31,37 MB (102,0 %); hotspot 31,37 MB (102,2 %), dos quais 31,35 MB pelo mapa BPF |

No contador móvel a app ficou 2 % a 3,5 % acima do kernel. Segundo a análise feita na altura, a diferença vem de o Android contar os cabeçalhos de cada segmento enquanto o driver agrega pacotes. No primeiro teste houve amostras por segundo acima de 210 Mbit/s. O segundo mostra que o tráfego do hotspot Wi-Fi passa quase todo pelo caminho acelerado. Os dois testes foram feitos com a versão 1.0.4; as correções seguintes não foram medidas de novo desta forma.

## Estado e limitações

Versão 1.0.7, protótipo funcional, instalada no telemóvel do autor. Foi escrita, compilada, testada e corrigida numa única sessão (22 de dezembro de 2026, sete versões) e ainda não tem uso prolongado.

Funciona no telemóvel de teste: serviço em primeiro plano, ícone com a taxa em primeiro lugar na barra de estado, contadores BPF, deteção das interfaces Wi-Fi e USB em partilha e consultas ao registo do Android.

Limitações conhecidas:

- **Formato do dump.** A leitura do dump do `tethering` depende do texto produzido por uma versão concreta do módulo. Outra versão de Android pode mudar os nomes das secções.
- **API escondida.** O acesso a `android.os.ServiceManager` é feito por reflexão. Versões futuras do Android podem bloqueá-lo.
- **Permissão `DUMP`.** Só se concede por ADB. Sem ela, o tráfego acelerado do hotspot não entra na taxa ao vivo.
- **Sem bytes por cliente.** A lista de clientes mostra fluxos ativos, não consumo.
- **Capacidade estimada.** É o valor que o Android calcula para a ligação. Não é uma medição.
- **Posição do ícone na barra de estado.** A ordem das notificações é decidida pelo sistema. A notificação é marcada como colorizada para ficar à frente, e no HyperOS do telemóvel de teste ficou em primeiro lugar. Noutros sistemas pode não ficar.
- **Arranque após reinício.** Por testar. O recetor de arranque está declarado no manifesto e o arranque automático do HyperOS foi ativado por ADB, mas o telemóvel de teste não foi reiniciado depois disso.
- **Consumo de bateria.** Por medir em uso prolongado. Só existe a medição de CPU de 60 segundos descrita em [Objetivos e decisões](#objetivos-e-decisões).
- **Compilação.** O `build.sh` só foi usado em Windows com Git Bash: depende do `cygpath` e dos executáveis `.exe` e `.bat` do SDK. Falha se o caminho da pasta do projeto tiver espaços.
- **Loja de aplicações.** A app declara `QUERY_ALL_PACKAGES` e um serviço em primeiro plano de uso especial. Não foi pensada para a Play Store.
- **Interface.** Só em português, só em modo retrato, sem testes automáticos.

## Próximos passos

- Confirmar que o serviço volta sozinho depois de reiniciar o telemóvel.
- Medir o consumo de bateria ao fim de alguns dias de uso.

## Segurança e privacidade

- A app não declara a permissão `INTERNET`. Nada sai do telemóvel.
- Os dados ficam no armazenamento privado da app (`registo.db` e preferências). A cópia de segurança pelo sistema está desligada (`allowBackup="false"`).
- Permissões declaradas: `ACCESS_NETWORK_STATE`, `READ_PHONE_STATE`, `PACKAGE_USAGE_STATS`, `POST_NOTIFICATIONS`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE`, `RECEIVE_BOOT_COMPLETED`, `QUERY_ALL_PACKAGES`, `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` e `DUMP`.
- A permissão `DUMP` dá acesso de leitura aos dumps de serviços do sistema. A app só pede o do serviço `tethering`.
- A página "Hotspot" mostra no ecrã o IP e o MAC dos clientes ligados. Esses dados não são gravados.
- Ficaram fora do repositório o keystore de assinatura, os APK e as pastas intermédias de compilação. O `build.sh` lê a palavra-passe do keystore da variável de ambiente `KS_PASS`.

## Projetos relacionados

- [netwidget](https://github.com/stonedgelight/netwidget): o antecessor. Widget de débito para Ubuntu e scripts de diagnóstico que medem o mesmo percurso (PC, hotspot Android, rede 4G/5G) do lado do PC.
- android-hotspot-toolkit: registo do hotspot por minuto no próprio telemóvel, diagnóstico por ADB e guias. A ideia de ler os contadores do hotspot no dump do `tethering` nasceu aí, num script de shell, antes de passar para esta app.

## Como foi feito

Desenvolvido pelo autor numa sessão de trabalho com o Claude Code, com o telemóvel ligado por ADB: cada alteração foi compilada, instalada e verificada no aparelho real, e as medições foram comparadas com os contadores do kernel.

## Licença

MIT. Dependências de terceiros mantêm as suas licenças. A app não inclui código nem binários de terceiros. O texto da licença está em [LICENSE](LICENSE).

---
André Carmo · andrecarmo.pt
