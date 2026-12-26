# Nômade

[English](README.md)

Mod de sobrevivência para **Hytale 0.8.3**. Siga um marcador móvel enquanto o mundo fica mais difícil. A distância ao marcador pode fortalecer criaturas e transformar blocos próximos. O tempo de jogo e a distância ao spawn também podem fortalecer criaturas, inclusive quando você alcança o marcador.

## Instalação

1. Baixe o JAR pelo [CurseForge](https://www.curseforge.com/hytale/mods/nomad-nomade) ou pelas [releases do GitHub](https://github.com/KevinAssis/Nomade/releases/latest).
2. Em jogo solo, coloque o JAR em `UserData/Mods` e habilite o Nômade no mundo escolhido. No servidor dedicado, use a pasta `mods`. Remova versões anteriores do JAR da mesma pasta antes de iniciar.
3. Abra o mapa para localizar o marcador **Nômade**. No HUD, acompanhe a distância, o rumo, o tempo de jogo e os efeitos na sua posição.

O perfil padrão **Fácil** move o Nômade em linha reta a 0,01 bloco por segundo. O raio seguro de 120 blocos dá cerca de 3 horas e 20 minutos para quem permanece no spawn montar bancadas, colocar baús, reunir suprimentos e se preparar para migrar. A atualização preserva os valores já gravados em cada mundo.

O mod vem configurado para o mundo de nome interno `default`. O Hytale gera `mods/KevinAssis_Nomade/nomade.json` ao carregar o mod. Essa pasta `mods` é a pasta de dados do servidor, inclusive quando ele roda integrado ao cliente. Use `worlds` para selecionar os mundos da partida. Ao editar o JSON fora do jogo, reinicie o servidor para carregar as mudanças. Consulte o [JSON padrão](src/main/resources/nomade-defaults.json) para ver todas as chaves. Um arquivo parcial herda as chaves ausentes.

As conversões alteram permanentemente o terreno e podem remover blocos construídos, inclusive baús e bancadas vazios. O mod poupa baús com itens, bancadas em uso ou com materiais e outras entidades de bloco que não consegue inspecionar. Em um mundo existente, faça uma cópia do save antes de ativar o mod ou use `probability: 0` nas conversões que deseja desligar.

## Configuração durante o jogo

Use **`/nomade`** ou **`/nomad`** para abrir o menu. O HUD e o menu seguem o idioma do jogador (português do Brasil ou inglês). O comando e as ações do menu exigem o grupo de operador do Hytale. No modo solo, o dono do mundo pode ativar a própria permissão com `/op self`.

O menu tem categorias para mundos e HUD, marcador, órbita, criaturas, caçador, blocos e progressão por tempo ou distância. Ele mantém as edições ao mudar de categoria ou página. **Salvar e aplicar** valida e grava todos os campos em `nomade.json`. Os mundos aplicam os novos valores no próximo tick, inclusive os multiplicadores dos NPCs já vivos e a posição do HUD. Conversões de blocos e novas aparições seguem seus intervalos. Um intervalo alterado começa a contar no momento em que a alteração é aplicada.

**Prévia** simula os valores do HUD para um jogador com as configurações do rascunho. Escolha separadamente a distância ao Nômade, a distância ao spawn (em blocos) e o tempo de jogo ativo (em minutos). As três listas têm amostras de 0 a 10.000.

**Recarregar** descarta o rascunho local e exibe a configuração em uso. Se outro operador salvar durante sua edição, o menu pede que você recarregue antes de tentar salvar novamente.

## Perfis JSON entre mundos

No menu `/nomade`, abra **Perfis JSON**. O mod disponibiliza os perfis Fácil, Padrão e Difícil quando essa tela é aberta e preserva arquivos de perfil existentes. Em jogo solo, os perfis ficam em **`UserData/NomadeProfiles`**, uma pasta da instalação compartilhada por todos os saves. Em servidor dedicado, ficam em `mods/KevinAssis_Nomade/profiles`.

- **Exportar JSON** grava os valores mostrados no menu e as alterações ainda em rascunho em `<nome>.json`. A configuração ativa do mundo fica como estava. Para substituir um perfil com o mesmo nome, confirme em **Substituir JSON**.
- **Importar e aplicar** carrega o perfil escolhido e grava suas configurações no mundo aberto. Os efeitos passam a usar os novos valores no próximo tick.
- Para mover um perfil entre instalações, copie o JSON para a pasta de perfis da outra instalação e use **Atualizar lista**. Você também pode substituir o arquivo na pasta compartilhada e importá-lo novamente. Um `nomade.json` existente pode ser copiado para essa pasta com o nome desejado.

Os perfis contêm regras, rotas, equipamento e HUD. O tempo acumulado e a posição do marcador são dados do mundo. A rota importada pode reposicionar o marcador pelas regras de troca de rota. Use nomes de até 32 caracteres com letras, números, hífen ou sublinhado.

## Rotas do marcador

| `beacon.route` | Movimento e controles |
| --- | --- |
| `STRAIGHT` | É o padrão. Segue em linha reta desde o spawn a `speed` blocos por segundo, no rumo `initialHeading`. Com `origin` fora do spawn, segue no sentido que se afasta do spawn pela própria linha entre os dois pontos. |
| `COMET` | Faz curvas contínuas em torno do spawn. Começa a `periapsis` blocos dele e percorre uma volta em `periodSeconds`. Ao longo do tempo, as aproximações e os trechos mais distantes se afastam do centro, que pode ser definido em `origin`. |
| `ZIGZAG` | Alterna os rumos `initialHeading ± turnDegrees` a cada `legSeconds`. Usa `speed`. |
| `RANDOM_LEGS` | Rota da primeira versão. A semente do mundo determina o desvio de cada trecho em relação a `initialHeading`, limitado a `turnDegrees`. A velocidade e a duração do trecho são configuráveis. |
| `STATIONARY` | Mantém o marcador parado. Em um mundo novo, começa no spawn ou em `origin`. |

A duração do trecho é o tempo entre mudanças de direção em zigue-zague ou trechos aleatórios. Multiplique a velocidade pela duração para obter a distância de cada trecho. A 0,01 bloco por segundo, 150 segundos rendem 1,5 bloco. Ao fim de cada trecho, o marcador vira na hora e segue na mesma velocidade, sem pausa. A duração do trecho só vale para zigue-zague e rota aleatória.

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

As três fontes podem atuar juntas. Cada uma tem curvas próprias de **HP máximo, dano, cadência, caminhada, corrida, surgimento e visão** para criaturas comuns e para o caçador.

| Fonte | Configuração | Entrada da curva |
| --- | --- | --- |
| Distância do marcador | `creatures`, `hunter`, `beacon.safeRadius`, `beacon.distanceUnit` | Distância horizontal excedente ao raio do marcador, dividida por `distanceUnit`. |
| Tempo de jogo | `progression.time`, `timeGraceSeconds`, `timeUnitSeconds` | Segundos ativos após a carência, divididos por `timeUnitSeconds`. No Fácil, começa após 3 horas e 20 minutos de jogo ativo. |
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

Seja `x` a entrada da curva e `r` o `rate`. Todas as curvas começam em ×1. Use `cap: 0` para remover o teto configurado. A curva saturante precisa de um valor de chegada e se aproxima de ×2 quando o teto é zero.

| `type` | Fórmula antes do limite |
| --- | --- |
| `CONSTANT` | `1` |
| `AFFINE` | `1 + r*x` |
| `EXPONENTIAL` | `exp(r*x)` |
| `QUADRATIC` | `1 + (r*x)^2` |
| `LOGARITHMIC` | `1 + ln(1 + r*x)` |
| `SATURATING` | `1 + (cap-1)*(1 - exp(-r*x))` |

A curva afim dá um aumento previsível. A saturante cresce mais no começo e depois se aproxima cada vez mais do teto. Com teto ×2, o ganho fica menor à medida que a curva se aproxima de ×2. Exponencial e quadrática tornam as distâncias maiores mais exigentes.

### Criaturas e caçador

- Os NPCs são atualizados no primeiro tick e a cada 250 ms enquanto carregados. A proporção de HP atual é preservada. O multiplicador de surgimento nativo gera tentativas extras perto de NPCs surgidos pelo jogo, com limites por evento e por região.
- A cadência acelera temporizadores do papel do NPC e a pausa de ataque. As velocidades de caminhada e corrida são escolhidas pela intensidade do deslocamento solicitado pela IA terrestre. O efeito depende de quais temporizadores e movimentos o papel usa.
- O caçador do Nômade deriva do [PvPArena](https://github.com/KevinAssis/PvPArena). Pode alternar entre arco e corpo a corpo, usar guardas e procurar a última posição vista do alvo. Caçadores surgem individualmente. A pressão pode aumentar a quantidade esperada por jogador e encurtar a rodada, até o mínimo configurável de 1 segundo. O limite local aceita até 100, com `-1` para remover o limite e `0` para desativar aparições. Limites altos podem sobrecarregar o servidor. O JAR já inclui o papel do caçador. Após 30 segundos sem jogadores próximos em aventura, caçadores e NPCs extras começam a desaparecer.

- A visão das criaturas comuns escala o alcance dos sensores visuais e o campo de visão dos papéis que têm esses controles. Os caçadores usam uma curva própria para o alcance.
- A perseguição tem duas chances independentes. Uma dá ao caçador a posição temporária do jogador fora do alcance visual, a partir de 3.000 blocos do Nômade no perfil Fácil. A outra permite tentar quebrar um obstáculo próximo enquanto seguem a coordenada. A quebra vem desligada no Fácil e preserva baús e blocos com inventário.

### Equipamento do caçador

No `/nomade`, use as categorias **Equipamento - chances** e **Equipamento - [materiais]**. As mesmas opções ficam em `hunter.equipment` no JSON. O kit é sorteado na aparição. Caçadores já presentes conservam os itens que receberam.

- As adagas podem substituir a espada. As chances de arco, escudo, elmo, peitoral, luvas e grevas são independentes. Cada uma usa `base × curva(pressão)`, com limite de 100%. Base zero desativa a opção. As peças de armadura sorteadas usam um único nível de material por caçador.
- Há oito níveis, de rústico, cobre, bronze e ferro a tório, cobalto, adamantita e mithril. Cada nível tem pressão mínima, curva e pesos separados para espada, adagas, arco, escudo e armadura. Peso zero exclui essa combinação. Rústico só tem armas. Bronze tem armas e armadura. A espada tem pelo menos um nível disponível desde o início.
- A pressão soma distância excedente ao marcador, tempo ativo após a carência e distância excedente ao spawn. Usa as mesmas unidades da configuração de dificuldade, com pesos próprios em `beaconWeight`, `timeWeight` e `spawnDistanceWeight`. Uma fonte de progressão desativada contribui com zero. Cada nível entra no sorteio quando atinge `minimumPressure`. Depois disso, seu peso efetivo é o peso base multiplicado pela curva do nível, aplicada à pressão que exceder esse mínimo.
- O material da arma aplica `damageMultiplier` sobre o dano do caçador, junto com as curvas normais de dano. O ataque corpo a corpo usa o material da espada ou das adagas. O projétil usa o material do arco. A armadura usa a proteção do item nativo do Hytale.

Por exemplo, para liberar adamantita a partir da pressão 3 e torná-la mais comum para espadas e armaduras, inclua as chaves a seguir. Os demais pesos e as chances de equipar peças são herdados do [JSON padrão](src/main/resources/nomade-defaults.json).

```json
{
  "hunter": {
    "equipment": {
      "tiers": {
        "ADAMANTITE": {
          "minimumPressure": 3,
          "swordWeight": 0.6,
          "armorWeight": 0.8,
          "curve": { "type": "AFFINE", "rate": 0.5, "cap": 5 }
        }
      }
    }
  }
}
```

## Blocos e HUD

Ar, água e lava têm intervalos, probabilidades e curvas separados em `blocks`. Essas probabilidades dependem apenas da distância ao marcador. A probabilidade de cada conversão soma as contribuições de todos os jogadores cujo raio alcança o bloco, até 100%. Baús vazios seguem as regras dos blocos comuns. Bancadas têm um viés próprio e baús com itens usam apenas as regras dos selos. O antigo `blocks.chestBias` deixa de ter efeito. Quando mais de uma conversão é sorteada no mesmo tick, o jogo escolhe uniformemente entre as conversões sorteadas. A transformação afeta blocos sólidos já carregados e usa a célula principal de blocos com várias células.

O HUD mostra as chances antes desse desempate, os fatores acumulados das criaturas e do caçador, as aparições esperadas e os temporizadores. Em `hud`, escolha um dos quatro cantos e personalize margens e largura.

## Selos de baú

O selo vem desativado por padrão. No menu **`/nomade` → Selos de baú**, configure a probabilidade base, a curva de distância e o intervalo entre sorteios. O selo afeta baús com itens dentro do raio de blocos de jogadores em modo aventura que estejam fora da zona segura do marcador. Os bônus dos jogadores próximos se somam para cada baú.

O aviso informa as coordenadas do baú e o prazo para esvaziá-lo. Se ainda houver itens ao fim do prazo, o selo bloqueia a abertura e a quebra direta do baú por jogadores. Para recuperá-lo, interaja com ele e fique a até três blocos até terminar a contagem. Sair do alcance, morrer ou desconectar interrompe a tentativa. O selo também expira sozinho. O baú e o inventário ficam no lugar e recebem um período de proteção contra outro selo após a liberação ou quando o aviso é evitado ao esvaziar o baú. Os prazos do aviso, do selo e da proteção continuam contados quando o mundo está fechado. Retome uma recuperação interrompida interagindo de novo.

Neste exemplo, o sorteio acontece a cada 30 segundos, começa em 2% por jogador próximo e pode chegar a 20% por jogador conforme a distância ao marcador.

```json
{
  "blocks": {
    "chestSeal": {
      "intervalSeconds": 30,
      "probability": 0.02,
      "warningSeconds": 120,
      "sealSeconds": 90,
      "unlockSeconds": 8,
      "cooldownSeconds": 120,
      "distance": { "type": "EXPONENTIAL", "rate": 0.35, "cap": 10 }
    }
  }
}
```

## Compilação e teste

Use Java 25 e os arquivos de uma instalação do Hytale 0.8.3.

```sh
export HYTALE_SERVER_JAR=/caminho/para/Server/HytaleServer.jar
./gradlew build
./scripts/test-local.sh
```

O JAR fica em `build/libs/`. O teste abre um servidor isolado em `127.0.0.1:5579` com universo, mods e logs temporários. `NOMADE_TEST_PORT` troca a porta e `HYTALE_ASSETS` permite escolher outro `Assets.zip`. O teste cobre as rotas, a progressão, o carregamento de estado, as conversões, a sobreposição de probabilidades, os selos de baú, o surgimento e equipamento do caçador, HP, dano, recarga de NPCs, permissão de operador, comandos do HUD e do menu, aplicação ao vivo e exportação, substituição e importação de perfis compartilhados. A renderização das telas e o comportamento em perseguições completas requerem teste com cliente conectado.

Código sob a [licença MIT](LICENSE).

Relate problemas no [GitHub Issues](https://github.com/KevinAssis/Nomade/issues).
