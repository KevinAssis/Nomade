# Nômade

Mod de sobrevivência para **Hytale 0.8.3**. Siga um marcador móvel enquanto o mundo fica mais difícil. A distância ao marcador pode fortalecer criaturas e transformar blocos próximos. O tempo de jogo e a distância ao spawn também podem fortalecer criaturas, inclusive quando você alcança o marcador.

## Instalação

1. Baixe o JAR em [Releases](https://github.com/KevinAssis/Nomade/releases/latest).
2. Em jogo solo, coloque o JAR em `UserData/Mods` e habilite o Nômade no mundo escolhido. No servidor dedicado, use a pasta `mods`. Remova versões anteriores do JAR da mesma pasta antes de iniciar.
3. Abra o mapa para localizar o marcador **Nômade**. No HUD, acompanhe a distância, o rumo, o tempo de jogo e os efeitos na sua posição.

O mod vem configurado para o mundo de nome interno `default`. O Hytale gera `mods/KevinAssis_Nomade/nomade.json` ao carregar o mod. Essa pasta `mods` é a pasta de dados do servidor, inclusive quando ele roda integrado ao cliente. Use `worlds` para selecionar os mundos da partida. Ao editar o JSON fora do jogo, reinicie o servidor para carregar as mudanças. Consulte o [JSON padrão](src/main/resources/nomade-defaults.json) para ver todas as chaves. Um arquivo parcial herda as chaves ausentes.

As conversões alteram o terreno e podem remover o conteúdo de baús. Em um mundo existente, faça uma cópia do save antes de ativar o mod ou use `probability: 0` nas conversões que deseja desligar.

## Configuração durante o jogo

Use **`/nomade`** para abrir o menu. O comando e as ações do menu exigem o grupo de operador do Hytale. No modo solo, o dono do mundo pode ativar a própria permissão com `/op self`.

O menu tem categorias para mundos e HUD, marcador, órbita, criaturas, caçador, blocos e progressão por tempo ou distância. Ele mantém as edições ao mudar de categoria ou página. **Salvar e aplicar** valida e grava todos os campos em `nomade.json`. Os mundos aplicam os novos valores no próximo tick, inclusive os multiplicadores dos NPCs já vivos e a posição do HUD. Conversões de blocos e novas aparições seguem seus intervalos. Um intervalo alterado começa a contar no momento em que a alteração é aplicada.

**Recarregar** descarta o rascunho local e exibe a configuração em uso. Se outro operador salvar durante sua edição, o menu pede que você recarregue antes de tentar salvar novamente.

## Rotas do marcador

| `beacon.route` | Movimento e controles |
| --- | --- |
| `STRAIGHT` | É o padrão. Segue em linha reta desde o spawn a `speed` blocos por segundo, no rumo `initialHeading`. Com `origin` fora do spawn, segue no sentido que se afasta do spawn pela própria linha entre os dois pontos. |
| `COMET` | Faz curvas contínuas em torno do spawn. Começa a `periapsis` blocos dele e percorre uma volta em `periodSeconds`. Ao longo do tempo, as aproximações e os trechos mais distantes se afastam do centro, que pode ser definido em `origin`. |
| `ZIGZAG` | Alterna os rumos `initialHeading ± turnDegrees` a cada `legSeconds`. Usa `speed`. |
| `RANDOM_LEGS` | Rota da primeira versão. A semente do mundo determina o desvio de cada trecho em relação a `initialHeading`, limitado a `turnDegrees`. A velocidade e a duração do trecho são configuráveis. |
| `STATIONARY` | Mantém o marcador parado. Em um mundo novo, começa no spawn ou em `origin`. |

Os rumos usam graus, com 0° ao norte e 90° a leste. `origin` aceita `{"x": 0, "y": 100, "z": 0}`. Na ausência de um ponto de spawn do mundo, o mod usa a posição do primeiro jogador em aventura.

Em modo cometa, `apoapsis` é a distância máxima inicial da órbita, `growthPerOrbit` determina o ritmo de expansão, `maxApoapsis` limita o afastamento e `periapsisGrowthFraction` define quanto desse crescimento também desloca a passagem mais próxima. Com o valor padrão positivo, o marcador passa cada vez menos tempo perto do spawn. A velocidade varia ao longo da volta e é controlada indiretamente pela duração e pelos raios. `previewSeconds` define o intervalo da previsão de rumo no HUD.

### Exemplo de órbita

```json
{
  "beacon": {
    "route": "COMET",
    "initialHeading": 45,
    "orbit": {
      "periodSeconds": 1500,
      "periapsis": 16,
      "apoapsis": 250,
      "growthPerOrbit": 100,
      "maxApoapsis": 1600,
      "periapsisGrowthFraction": 0.45
    }
  }
}
```

O tempo e a posição são gravados no `Nomade-beacon.json` de cada mundo. O relógio avança quando o mundo está rodando com pelo menos um jogador vivo em modo aventura. Uma gravação antiga mantém o ponto e começa a medir tempo a partir da atualização. Mudar para `COMET` recalcula a posição na órbita com o tempo já acumulado. Para reiniciar simultaneamente a rota e a idade do mundo, guarde o arquivo de estado em outro lugar com o jogo fechado.

## Dificuldade das criaturas

As três fontes podem atuar juntas. Cada uma tem curvas próprias de **HP máximo, dano, cadência, caminhada, corrida e surgimento** para criaturas comuns e para o caçador.

| Fonte | Configuração | Entrada da curva |
| --- | --- | --- |
| Distância do marcador | `creatures`, `hunter`, `beacon.safeRadius`, `beacon.distanceUnit` | Distância horizontal excedente ao raio do marcador, dividida por `distanceUnit`. |
| Tempo de jogo | `progression.time`, `timeGraceSeconds`, `timeUnitSeconds` | Segundos ativos após a carência, divididos por `timeUnitSeconds`. Por padrão, começa após 20 minutos. |
| Distância do spawn | `progression.fromSpawn`, `spawnSafeRadius`, `spawnDistanceUnit` | Distância horizontal excedente à zona do spawn, dividida por `spawnDistanceUnit`. Por padrão, começa após 256 blocos. Use `progression.spawnOrigin` para definir outro ponto de referência. |

Dentro da zona do marcador, tempo e distância do spawn continuam contando. Para cada NPC, os bônus espaciais dos jogadores próximos se somam. O bônus de tempo é aplicado uma vez por NPC. Dois bônus de ×1,3 na mesma estatística juntos dão ×1,6. Os limites de cada curva são aplicados antes da soma.

Desative uma fonte inteira com `enabled: false` em `progression.time` ou `progression.fromSpawn`. Para neutralizar uma estatística específica, use `CONSTANT`. O exemplo abaixo deixa criaturas comuns ganharem 20% de HP por unidade de tempo após meia hora de jogo, até que o multiplicador dessa fonte alcance ×2. As chaves ausentes continuam com os valores padrão.

```json
{
  "progression": {
    "timeGraceSeconds": 1800,
    "timeUnitSeconds": 1800,
    "time": {
      "creatures": {
        "health": { "type": "AFFINE", "rate": 0.2, "cap": 2 }
      }
    },
    "fromSpawn": { "enabled": false }
  }
}
```

### Curvas

Seja `x` a entrada da curva e `r` o `rate`. Todas as curvas começam em ×1 e têm limite `cap`.

| `type` | Fórmula antes do limite |
| --- | --- |
| `CONSTANT` | `1` |
| `AFFINE` | `1 + r*x` |
| `EXPONENTIAL` | `exp(r*x)` |
| `QUADRATIC` | `1 + (r*x)^2` |
| `LOGARITHMIC` | `1 + ln(1 + r*x)` |
| `SATURATING` | `1 + (cap-1)*(1 - exp(-r*x))` |

A curva afim dá um aumento previsível. A saturante é adequada para cadência e começa a suavizar ainda antes do limite. Exponencial e quadrática tornam as distâncias maiores mais exigentes.

### Criaturas e caçador

- Os NPCs são atualizados no primeiro tick e a cada 250 ms enquanto carregados. A proporção de HP atual é preservada. O multiplicador de surgimento nativo gera tentativas extras perto de NPCs surgidos pelo jogo, com limites por evento e por região.
- A cadência acelera temporizadores do papel do NPC e a pausa de ataque. As velocidades de caminhada e corrida são escolhidas pela intensidade do deslocamento solicitado pela IA terrestre. O efeito depende de quais temporizadores e movimentos o papel usa.
- O caçador do Nômade deriva do [PvPArena](https://github.com/KevinAssis/PvPArena). Pode alternar entre arco e corpo a corpo, usar guardas e procurar a última posição vista do alvo. Sua configuração controla o intervalo de aparições, o número médio inicial por jogador exposto e o limite local. O JAR já inclui o papel do caçador. Após 30 segundos sem jogadores próximos em aventura, caçadores e NPCs extras começam a desaparecer.

## Blocos e HUD

Ar, água e lava têm intervalos, probabilidades e curvas separados em `blocks`. Essas probabilidades dependem apenas da distância ao marcador. A probabilidade de cada conversão soma as contribuições de todos os jogadores cujo raio alcança o bloco, até 100%. Baús e bancadas têm vieses separados, que podem crescer com a distância. Quando mais de uma conversão é sorteada no mesmo tick, o jogo escolhe uniformemente entre as conversões sorteadas. A transformação afeta blocos sólidos já carregados e usa a célula principal de blocos com várias células.

O HUD mostra as chances antes desse desempate, os fatores acumulados das criaturas e do caçador, as aparições esperadas e os temporizadores. Em `hud`, escolha um dos quatro cantos e personalize margens e largura.

## Compilação e teste

Use Java 25 e os arquivos de uma instalação do Hytale 0.8.3.

```sh
export HYTALE_SERVER_JAR=/caminho/para/Server/HytaleServer.jar
./gradlew build
./scripts/test-local.sh
```

O JAR fica em `build/libs/`. O teste abre um servidor isolado em `127.0.0.1:5579` com universo, mods e logs temporários. `NOMADE_TEST_PORT` troca a porta e `HYTALE_ASSETS` permite escolher outro `Assets.zip`. O teste cobre as rotas, a progressão, o carregamento de estado, as conversões, a sobreposição de probabilidades, o surgimento do caçador, HP, dano, recarga de NPCs, permissão de operador, comandos do HUD e do menu e aplicação ao vivo. A renderização das telas e o comportamento em perseguições completas requerem teste com cliente conectado.

Código sob a [licença MIT](LICENSE).
