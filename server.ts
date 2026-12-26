import "dotenv/config";
import express from "express";
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { GoogleGenAI } from "@google/genai";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const PORT = Number(process.env.PORT) || 3000;
const isProd = process.env.NODE_ENV === "production";

const ai = new GoogleGenAI({
  apiKey: process.env.GEMINI_API_KEY,
  httpOptions: { headers: { "User-Agent": "aistudio-build" } },
});

const SINGLE_RIDE_PROPERTIES = {
  hasRideOffer: {
    type: "boolean",
    description:
      "True if the region clearly shows an incoming ride offer / trip request card from Uber, 99, or InDrive.",
  },
  app: {
    type: "string",
    enum: ["Uber", "99", "InDrive", "Waze", "Outro"],
    description: "Identified ride-hailing or navigation app.",
  },
  category: {
    type: "string",
    description:
      "Ride category normalized for 99: 'Pop', 'Pop Express', 'Plus', 'Negocia', '99 Eletric Pro', '99 Moto', '99 Entrega', '99 Táxi', '99 Comfort', '99 Mulher' (or exact visible category label on the card); for Uber: 'Uber X', 'Priority', 'Comfort', 'Black', 'Green', 'Exclusivo'; 'Navegação' (for Waze); or visible InDrive category.",
  },
  fareBRL: {
    type: "number",
    description: "Total fare amount in Brazilian Reais (R$). 0 if not visible.",
  },
  pickupDistanceKm: {
    type: "number",
    description: "Distance in km to pickup location. 0 if not shown.",
  },
  pickupTimeMin: {
    type: "number",
    description: "Estimated minutes to reach pickup location. 0 if not shown.",
  },
  tripDistanceKm: {
    type: "number",
    description: "Distance in km of the actual passenger trip. 0 if not shown.",
  },
  tripTimeMin: {
    type: "number",
    description: "Estimated duration in minutes of the passenger trip. 0 if not shown.",
  },
  originAddress: {
    type: "string",
    description: "Pickup address or neighborhood if visible.",
  },
  destinationAddress: {
    type: "string",
    description: "Dropoff address or neighborhood if visible.",
  },
  passengerRating: {
    type: "string",
    description: "Passenger rating normalized with dot or comma as displayed (e.g., '4.85', '4.93', '4.90'). Empty string if absent.",
  },
  passengerTrips: {
    type: "string",
    description: "Passenger ride/review count if visible (e.g., '1659' from '★ 4,85 (1659)', '482 corridas', '+999 corridas'). Empty string if absent.",
  },
  paymentBadge: {
    type: "string",
    description: "Payment or profile verification badge if visible (e.g., 'Verificado', 'Cartão verif.', 'CPF e Cartão verif.', 'Perfil Premium', 'Plus · Dinheiro', 'Plus · Pgto. no app', 'Prioritário'). Empty string if absent.",
  },
  stopsCount: {
    type: "number",
    description: "Number of intermediate stops if visible (e.g., '1 parada(s)' -> 1). 0 if none.",
  },
  appDisplayedPerKm: {
    type: "number",
    description: "Estimated R$/km shown by the app itself (e.g., 'Est. de R$4,05/km' -> 4.05, 'R$4,24/km' -> 4.24, 'R$6,78/km' -> 6.78, 'R$6,80/km' -> 6.80). Do NOT put this value in fareBRL. 0 if not shown.",
  },
  dynamicBoost: {
    type: "string",
    description: "Dynamic pricing / surge / bonus text if visible (e.g., '+R$ 30,00 incluído', '+R$ 12,00 incluído', '1,9x', '1,8x', 'x1,9', 'x1,5', 'x1,4'). Empty string if absent.",
  },
  confidenceNote: {
    type: "string",
    description: "Short note in Brazilian Portuguese explaining what was read (always prioritizing the 1st card at the top of 99 'Solicitações' list, stops, or floating pills ignored).",
  },
};

const SINGLE_RIDE_REQUIRED = [
  "hasRideOffer",
  "app",
  "category",
  "fareBRL",
  "pickupDistanceKm",
  "pickupTimeMin",
  "tripDistanceKm",
  "tripTimeMin",
  "originAddress",
  "destinationAddress",
  "passengerRating",
  "passengerTrips",
  "paymentBadge",
  "stopsCount",
  "appDisplayedPerKm",
  "dynamicBoost",
  "confidenceNote",
];

const RIDE_ANALYSIS_SCHEMA = {
  type: "object",
  properties: SINGLE_RIDE_PROPERTIES,
  required: SINGLE_RIDE_REQUIRED,
};

const TABLET_SPLIT_SCHEMA = {
  type: "object",
  properties: {
    zones: {
      type: "array",
      description:
        "Exactly 3 entries corresponding to the 3 split-screen panes from left to right (or top to bottom): left, center, right.",
      items: {
        type: "object",
        properties: {
          zoneId: {
            type: "string",
            enum: ["left", "center", "right"],
            description: "Position of this pane in the 3-way split screen.",
          },
          ...SINGLE_RIDE_PROPERTIES,
        },
        required: ["zoneId", ...SINGLE_RIDE_REQUIRED],
      },
    },
  },
  required: ["zones"],
};

const TABLET_SPLIT_2_SCHEMA = {
  type: "object",
  properties: {
    zones: {
      type: "array",
      description:
        "Exactly 2 entries corresponding to the 2 split-screen panes (left/top mapped to 'left', right/bottom mapped to 'right').",
      items: {
        type: "object",
        properties: {
          zoneId: {
            type: "string",
            enum: ["left", "right"],
            description:
              "Position of this pane in the 2-way split screen ('left' for left or top pane, 'right' for right or bottom pane).",
          },
          ...SINGLE_RIDE_PROPERTIES,
        },
        required: ["zoneId", ...SINGLE_RIDE_REQUIRED],
      },
    },
  },
  required: ["zones"],
};

const REAL_APP_TRAINING_RULES =
  "REGRAS DE LEITURA TREINADAS EM TELAS REAIS DO BRASIL:\n" +
  "0) TELA DIVIDIDA EM 3 PARTES NO TABLET (Esquerda='left': 99 Motorista | Centro='center': Waze Navegação | Direita='right': Uber Driver):\n" +
  "   - RECONHECIMENTO SIMULTÂNEO: avalie TODAS as 3 janelas ao mesmo tempo. Se houver oferta na 99 E na Uber simultaneamente, marque hasRideOffer=true em AMBAS com seus respectivos dados independentes.\n" +
  "   - WAZE NO CENTRO: janela de navegação GPS (app='Waze', category='Navegação') -> SEMPRE hasRideOffer=false, fareBRL=0.\n" +
  "   - GANHOS DO DIA E MAPA OCIOSO (DESCONSIDERAR SEMPRE — NÃO É CORRIDA!): pílulas de saldo/valor recebido acumulado no topo (ex: 'R$184,89 ▾' ou 'R$167,46 ▾' na 99, 'R$ 67,05 ▾' ou 'R$ 349,29 ▾ Hoje' na Uber), bolhas de preço dinâmico no mapa (ex: '+R$ 11,25', '+R$ 7,50', '+R$ 6,25', '+R$ 5,75', 'R$ 12,50'), cartões de 'Missão' (ex: 'R$ 15 a mais por 10 viagens') e banners/anúncios (ex: '99 Abastece', preços de combustível 'R$3,74 / R$4,09') NUNCA são ofertas de corrida (hasRideOffer=false, fareBRL=0).\n" +
  "   - CARTÃO ESCURO DA 99 (QUALQUER CATEGORIA — Pop, Plus, Negocia, Pop Express, 99 Eletric Pro, 99 Moto, 99 Entrega, 99 Táxi, 99 Comfort, 99 Mulher ou qualquer outro selo antes de '· Pgto. no app / Dinheiro / Cartão / Pix'): com ou sem pílula '× Não afeta a TA', com botão 'Aceitar', 'Aceitar por R$...' ou 'Escolher', e com ou sem botões de contraproposta abaixo (ex: 'R$22,06', 'R$23,11', 'R$24,16'). Reconhecer SEMPRE como app='99', hasRideOffer=true, category=categoria exata visível no selo do cartão, fareBRL=valor principal da corrida (ex: 21.01 — NUNCA usar contrapropostas abaixo de 'Aceitar por' como fareBRL!), dynamicBoost=ex:'⚡1,3x', appDisplayedPerKm=ex:'R$1,80/km'.\n" +
  "1) UBER DRIVER (cartão claro com selos/badges no topo ex: 'UberX', 'UberX' + 'Exclusivo', 'Priority' + 'Exclusivo', 'Comfort', 'Black', botão azul 'Aceitar' ou botão escuro 'Tenho interesse' / 'Confirmar'):\n" +
  "   - Valor da corrida (fareBRL): número GRANDE em destaque no topo (ex: 'R$ 7,07' -> 7.07; 'R$ 18,08' -> 18.08; 'R$ 20,07' -> 20.07; 'R$ 67,08' -> 67.08; 'R$ 120,36' -> 120.36; 'R$ 137,07' -> 137.07).\n" +
  "   - PEGADINHAS UBER (NUNCA usar como fareBRL): 'Est. de R$1,79/km', 'Est. de R$1,68/km', 'Est. de R$3,54/km', 'Est. de R$1,63/km', 'Est. de R$4,05/km' vão em appDisplayedPerKm; '+R$ 1,45 incluída para retirada', '+R$ 2,75 incluído', '+R$ 30,00 incluído' ou '+R$ 12,00 incluído' vão em dynamicBoost (já estão INCLUÍDOS no fareBRL, não somar novamente!).\n" +
  "   - Categorias/badges no topo: se aparecer 'Priority' (mesmo acompanhado da tag 'Exclusivo'), normalize category='Priority'; 'UberX' (mesmo acompanhado da tag 'Exclusivo') -> category='Uber X'; se aparecer só 'Exclusivo' sem outra categoria, use 'Uber X' ou 'Exclusivo'.\n" +
  "   - Embarque (ícone pino oco/boneco azul acima da linha vertical): pode vir como '3 min (1.0 km)', '3 min (0.7 km)', '8 min (2.6 km)', '3 min (1.9 km)', '6 min • 1.2 km' ou '4 min • 0.6 km'. ATENÇÃO: a Uber exibe km entre parênteses ou após '•' e costuma usar PONTO decimal nas distâncias (ex: 1.0, 0.7, 1.9, 2.6, 1.3, 9.2, 10.2, 28.5, 37.3).\n" +
  "   - Viagem (ícone quadrado preto abaixo da linha vertical): pode vir como '24 minutos (10.2 km)', '5 minutos (1.3 km)', '19 minutos (9.2 km)', '1 h e 3 min • 28.5 km' -> tripTimeMin=63, tripDistanceKm=28.5, ou '1 h e 32 min (37.3 km)' -> tripTimeMin=92, tripDistanceKm=37.3. Aceite tanto 'min' quanto 'minutos' por extenso e SEMPRE converta horas para minutos (1 h = 60 min)!\n" +
  "   - Endereços quebrados em 2 linhas na Uber: junte a continuação do bairro/cidade numa única string limpa (ex: 'Avenida São Miguel, Ponte Rasa, São Paulo', 'Rua Catarina Lopes, 238, Itaquera, São Paulo', 'Av. Amador Bueno da Veiga, Penha de França, São Paulo' e 'Avenida Manuel Antônio Gonçalves, 560, Vila Medeiros, São Paulo').\n" +
  "   - PEGADINHA 'Viagem longa (mais de 45 min)': NÃO é o tempo da viagem! Ignore o '45 min' desse selo.\n" +
  "   - Passageiro: '★ 4,91 (827)' + selo 'Verificado' -> passengerRating='4.91', passengerTrips='827', paymentBadge='Verificado'; '★ 4,90 (897)' + selo 'Verificado' -> passengerRating='4.90', passengerTrips='897', paymentBadge='Verificado'; '★ 4,83 (77)' -> passengerRating='4.83', passengerTrips='77', paymentBadge=''.\n" +
  "   - Fundo de mapa/navegação atrás do cartão (ex: nomes de bairros em azul 'BURGO PAULISTA', 'CIDADE PATRIARCA', 'JARDIM COIMBRA', 'ARTUR ALVIM', 'VILA BEATRIZ', 'VILA LAÍS', 'MARANHÃO', 'Parque Ecológico do Tietê', 'Praça da Toco', rodovias 'BR-381', 'BR-116', 'RODOVIA AYRTON', comércios 'Smart Fit', 'Lavoisier Medicina Diagnóstica', 'Atacadão Vila Maria', 'RUA EVANS', cabeçalho '▲ Ir', '1,0 km • 15:13', 'Chegue antes de 16:14'): IGNORE completamente!\n" +
  "2) 99 MOTORISTA — MODELO A: Popup escuro de chamada (ex: 'Plus · Dinheiro' + 'Prioritário', ou 'Plus · Pgto. no app', com ou sem botão 'Aceitar' visível — às vezes só aparece o 'X' no topo direito e o cartão escuro termina após o destino):\n" +
  "   - Valor (fareBRL): número grande em branco no topo (ex: 'R$18,70' -> 18.70; 'R$199,60' -> 199.60). Multiplicador '⚡1,9x' ou '⚡1,8x' vai em dynamicBoost.\n" +
  "   - ATENÇÃO À CATEGORIA NA 99: se aparecer selo 'Plus · Dinheiro' (ou 'Pop · Cartão') junto com selo verde 'Prioritário', a categoria da corrida é 'Plus' (ou 'Pop'), NUNCA confunda 'Prioritário' da 99 com 'Priority' da Uber!\n" +
  "   - PEGADINHAS 99 (NUNCA usar como fareBRL): 'R$2,46 Tarifa base dinâmica incl.' ou 'R$2,23 Tarifa base dinâmica incl.' é apenas info da tarifa base já incluída; 'R$6,78/km' ou '4,88/km' (às vezes cortado como '88/km' pela bolha flutuante) vai em appDisplayedPerKm.\n" +
  "   - Passageiro e verificação: '★ 4,83 · 27 corridas ·' + 'CPF e Cartão verif.' -> passengerRating='4.83', passengerTrips='27 corridas', paymentBadge='CPF e Cartão verif.'; '★ 4,90 · 482 corridas · Cartão verif.' -> passengerRating='4.90', passengerTrips='482 corridas', paymentBadge='Cartão verif.'.\n" +
  "   - Embarque (ícone verde ↑): pode vir em km OU metros com vírgula decimal, ex: '5 min (843 m)' -> pickupTimeMin=5, pickupDistanceKm=0.843; '10 min (1,7 km)' -> pickupTimeMin=10, pickupDistanceKm=1.7.\n" +
  "   - Destino (ícone laranja ↓): '6 min (1,9 km)' -> tripTimeMin=6, tripDistanceKm=1.9; '87 min (39,2 km)' -> tripTimeMin=87, tripDistanceKm=39.2.\n" +
  "   - Endereços quebrados em 2 ou 3 linhas com ponto comercial + rua/bairro: junte tudo numa única string limpa (ex: 'Sushi Amador Bueno, Avenida Amador Bueno da Veiga, 2652 - Penha de França' e 'Rua Cel. João Rodrigues Bio, 144, Vila Costa Melo').\n" +
  "3) 99 MOTORISTA — MODELO B: Tela clara de lista '< Solicitações' / 'Escolha uma' / filtro 'Valor ▾' (botão amarelo 'Escolher', ícone de mapa no topo direito do card, rodapé 'Isso é tudo por enquanto', ex: 'Plus', 'Pop', 'electric-Pro'):\n" +
  "   - RECONHECIMENTO OBRIGATÓRIO: toda tela com cabeçalho '< Solicitações', 'Escolha uma' ou botão amarelo 'Escolher' É da 99 (app='99', hasRideOffer=true).\n" +
  "   - REGRA DE OURO (LER SEMPRE A 1ª DO TOPO DA TELA): se houver 1, 2 ou mais cartões visíveis na lista '< Solicitações', extraia SEMPRE e EXCLUSIVAMENTE o 1º cartão do TOPO da tela (logo abaixo de 'Escolha uma') nos campos principais do JSON! Ignore os cards abaixo nos campos principais (se quiser, resuma o 2º card apenas em confidenceNote).\n" +
  "   - Valor (fareBRL) do 1º card do topo: ex: 'R$18,70' -> 18.70; 'R$19,51', 'R$45,40', 'R$35,71'. Dinâmico em pílula amarela '⚡x1,9', 'x1,5' ou 'x1,4' vai em dynamicBoost. Pílula 'R$6,80/km', 'R$4,24/km', 'R$4,11/km', 'R$2,97/km' vai em appDisplayedPerKm.\n" +
  "   - Passageiro: '4,83 • 27 corridas • Cartão verif.' -> passengerRating='4.83', passengerTrips='27 corridas', paymentBadge='Cartão verif.'; '4,58 · +999 corridas · Perfil Premium' -> passengerRating='4.58', passengerTrips='+999 corridas', paymentBadge='Perfil Premium'.\n" +
  "   - Paradas intermediárias: '1 parada(s)' -> stopsCount=1.\n" +
  "   - Embarque/Destino: formato '(5 min 835 m) Sushi Amador Bueno, Avenida Amador Bueno da Veiga, 2652 - Penha de França' -> pickupTimeMin=5, pickupDistanceKm=0.835; '(6 min 1,9 km) Rua Cel. João Rodrigues Bio, 144, Vila Costa Melo' -> tripTimeMin=6, tripDistanceKm=1.9; '(8 min 1,9 km) Rua...' e '(13 min 2,7 km) Alameda...'. Ignore rodapé 'Isso é tudo por enquanto', filtro 'Valor ▾' / 'Km até o embarque' e o ícone de mapa.\n" +
  "   - Categorias 99 (aceite QUALQUER categoria exibida no selo do cartão e normalize as principais para): 'Pop', 'Pop Express', 'Plus', 'Negocia', '99 Eletric Pro', '99 Moto', '99 Entrega', '99 Táxi', '99 Comfort', '99 Mulher' (ex: 'electric-Pro' / 'Eletric Pro' -> '99 Eletric Pro'; '99Pop' -> 'Pop'; 'Plus' + 'Prioritário' -> 'Plus'; 'Negocia' / '99Negocia' -> 'Negocia'; qualquer outra categoria nova -> mantenha o nome visível no selo!).\n" +
  "   - Categorias Uber (normalize EXATAMENTE para): 'Uber X', 'Priority', 'Comfort', 'Black', 'Green' (ex: 'UberX' -> 'Uber X'; 'Priority' + 'Exclusivo' -> 'Priority').\n" +
  "4) BOLHAS, PÍLULAS E SOBREPOSIÇÕES FLUTUANTES (IGNORAR SEMPRE):\n" +
  "   - Pílula vertical escura do Click Certo no canto direito (com ícone amarelo de pausa '⏸' e setinha '⌄'), bolha preta flutuante 'Uber →', pílula cinza '»', mira azul com número '1', ícones da barra de status (ex: '210 m', '10 m', '99', bateria, relógio) são sobreposições de outros apps/sistema. NUNCA classifique uma tela da 99 como 'Uber' por causa de bolha flutuante!\n" +
  "   - Se uma bolha/pílula sobrepor parte do card (como o ícone de mapa do card na 99), ignore a pílula e leia normalmente todos os valores e textos do cartão.\n" +
  "5) UNIDADES: converta sempre metros para km (ex: 843 m = 0.843, 835 m = 0.835, 600 m = 0.6). Use ponto decimal nos campos numéricos JSON. Nunca invente valores ausentes (use 0).";

async function startServer() {
  const app = express();
  app.use(express.json({ limit: "14mb" }));

  app.get("/api/health", (_req, res) => {
    res.json({ ok: true });
  });

  app.post("/api/analyze-ride", async (req, res) => {
    try {
      const { imageBase64, mimeType, splitMode, zoneApps } = req.body ?? {};
      if (typeof imageBase64 !== "string" || !imageBase64.trim()) {
        res.status(400).json({ error: "Imagem da tela é obrigatória para leitura." });
        return;
      }

      if (!process.env.GEMINI_API_KEY) {
        res.status(500).json({
          error:
            "GEMINI_API_KEY não configurada no servidor. Configure a chave no painel Settings > Secrets.",
        });
        return;
      }

      const cleanBase64 = imageBase64.replace(/^data:[^;]+;base64,/, "").trim();
      const safeMime =
        typeof mimeType === "string" && mimeType.startsWith("image/")
          ? mimeType
          : "image/jpeg";

      const isTabletSplit3 = splitMode === "tablet_3";
      const isSplit2 = splitMode === "split_2";
      const isMultiSplit = isTabletSplit3 || isSplit2;

      const systemInstruction = isTabletSplit3
        ? "Você é um leitor OCR especializado em tablets Android com TELA DIVIDIDA EM 3 PARTES (Esquerda = 'left' geralmente 99 Motorista, Centro = 'center' geralmente Waze, Direita = 'right' geralmente Uber Driver). " +
          "Analise SIMULTANEAMENTE cada uma das 3 divisões da tela de forma totalmente independente. Se houver oferta na 99 e na Uber ao mesmo tempo, retorne hasRideOffer=true em ambas. " +
          "A janela do Waze ou mapas sem chamada de corrida (mesmo exibindo ganhos do dia no topo ou bolhas de dinâmica) deve SEMPRE retornar hasRideOffer=false e fareBRL=0.\n\n" +
          REAL_APP_TRAINING_RULES
        : isSplit2
          ? "Você é um leitor OCR especializado em celulares e tablets Android com TELA DIVIDIDA EM 2 PARTES (horizontal lado a lado ou vertical superior/inferior). " +
            "Mapeie a primeira janela (esquerda ou superior) como zoneId='left' e a segunda janela (direita ou inferior) como zoneId='right'. " +
            "Analise SIMULTANEAMENTE ambas as janelas de forma totalmente independente. Se houver oferta nas duas ao mesmo tempo, retorne hasRideOffer=true em ambas. " +
            "Qualquer janela de Waze ou mapa ocioso sem chamada de corrida deve retornar hasRideOffer=false e fareBRL=0.\n\n" +
            REAL_APP_TRAINING_RULES
          : "Você é um leitor OCR especializado em telas de aplicativos de transporte no Brasil (Uber Driver, 99 Motorista e InDrive). " +
            "Analise a captura de tela com precisão máxima. Se houver um cartão de oferta/chamada de corrida (ou lista '< Solicitações' da 99 — neste caso, leia SEMPRE o 1º cartão do topo da tela), defina hasRideOffer=true e extraia todos os valores em Reais (R$), quilômetros (km) e minutos (min). " +
            "Se a tela estiver apenas buscando corridas / mapa ocioso / ganhos do dia / Waze sem oferta, defina hasRideOffer=false.\n\n" +
            REAL_APP_TRAINING_RULES;

      const zoneHint =
        isTabletSplit3 && zoneApps
          ? ` Dica de configuração do tablet: Esquerda=${zoneApps.left ?? "99"}, Centro=${zoneApps.center ?? "Waze"}, Direita=${zoneApps.right ?? "Uber"}.`
          : isSplit2 && zoneApps
            ? ` Dica de configuração da tela dividida em 2: Esquerda/Superior=${zoneApps.left ?? "99"}, Direita/Inferior=${zoneApps.right ?? "Uber"}.`
            : "";

      const promptText = isTabletSplit3
        ? `Analise simultaneamente as 3 partes da tela dividida do tablet (left, center, right) seguindo as regras reais da 99 (incluindo Negocia e Solicitações), Waze e Uber (ignorando ganhos do dia no topo, bolhas de dinâmica no mapa e anúncios como 99 Abastece). Retorne os dados independentes de cada janela para cálculo de R$/km e R$/hora.${zoneHint}`
        : isSplit2
          ? `Analise simultaneamente as 2 partes da tela dividida ('left' = esquerda ou superior, 'right' = direita ou inferior) seguindo as regras reais da 99, Uber, InDrive e Waze (ignorando ganhos do dia no topo, bolhas de dinâmica no mapa e anúncios). Retorne os dados independentes de cada janela para cálculo de R$/km e R$/hora.${zoneHint}`
          : "Extraia com precisão os dados da chamada de corrida (Uber, 99 ou InDrive) visível nesta foto/print para cálculo de R$/km, R$/hora e lucro líquido. Na tela '< Solicitações' / 'Escolha uma' da 99, reconheça sempre como app='99' e leia SEMPRE o 1º cartão do topo da tela. Ignore ganhos do dia, bolhas de dinâmica do mapa e anúncios. Atenção a metros (ex: '843 m' = 0.843 km, '835 m' = 0.835 km), durações com horas ('1 h e 3 min' = 63 min), bônus 'incluído', 'Tarifa base dinâmica incl.', 'R$/km' e bolhas flutuantes. Retorne apenas o JSON estruturado.";

      const interaction = await ai.interactions.create({
        model: "gemini-4-hydrogen",
        system_instruction: systemInstruction,
        input: [
          {
            type: "image",
            mime_type: safeMime,
            data: cleanBase64,
          },
          {
            type: "text",
            text: promptText,
          },
        ],
        generation_config: {
          thinking_level: "low",
        },
        response_format: {
          type: "text",
          mime_type: "application/json",
          schema: isTabletSplit3
            ? TABLET_SPLIT_SCHEMA
            : isSplit2
              ? TABLET_SPLIT_2_SCHEMA
              : RIDE_ANALYSIS_SCHEMA,
        },
        store: false,
      });

      const rawText = interaction.output_text?.trim();
      if (!rawText) {
        res.status(502).json({ error: "Resposta vazia do modelo de leitura de tela." });
        return;
      }

      const parsed = JSON.parse(rawText);
      if (isMultiSplit) {
        res.json({
          splitMode: isSplit2 ? "split_2" : "tablet_3",
          zones: parsed.zones ?? [],
        });
      } else {
        res.json({
          splitMode: splitMode === "tablet_1" ? "tablet_1" : "phone",
          analysis: parsed,
        });
      }
    } catch (error: unknown) {
      const errObj = error as { status?: number; message?: string };
      const status = typeof errObj?.status === "number" ? errObj.status : 500;
      const message =
        errObj?.message || "Erro ao analisar a captura de tela no servidor.";
      console.error("[/api/analyze-ride]", status, message);
      res.status(status >= 400 && status < 600 ? status : 500).json({ error: message });
    }
  });

  if (!isProd) {
    const { createServer: createViteServer } = await import("vite");
    const vite = await createViteServer({
      server: { middlewareMode: true },
      appType: "spa",
    });
    app.use(vite.middlewares);
  } else {
    const distPath = path.resolve(__dirname, "dist");
    app.use(express.static(distPath));
    app.get("/{*path}", (_req, res) => {
      const indexFile = path.join(distPath, "index.html");
      if (fs.existsSync(indexFile)) {
        res.sendFile(indexFile);
      } else {
        res.status(404).send("Build not found. Run npm run build first.");
      }
    });
  }

  app.listen(PORT, "0.0.0.0", () => {
    console.log(`CLICK CERTO server listening on http://0.0.0.0:${PORT}`);
  });
}

startServer();
