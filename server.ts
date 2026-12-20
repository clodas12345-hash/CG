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
    enum: ["Uber", "99", "InDrive", "Outro"],
    description: "Identified ride-hailing app.",
  },
  category: {
    type: "string",
    description:
      "Ride category normalized strictly to one of: 'Pop', 'Pop Express', 'Plus', '99 Eletric Pro' (for 99); 'Uber X', 'Priority', 'Comfort', 'Black', 'Green', 'Exclusivo' (for Uber); or visible InDrive category.",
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
    description: "Payment or profile verification badge if visible (e.g., 'Verificado', 'Cartão verif.', 'Perfil Premium', 'Plus · Pgto. no app', 'Prioritário'). Empty string if absent.",
  },
  stopsCount: {
    type: "number",
    description: "Number of intermediate stops if visible (e.g., '1 parada(s)' -> 1). 0 if none.",
  },
  appDisplayedPerKm: {
    type: "number",
    description: "Estimated R$/km shown by the app itself (e.g., 'Est. de R$4,05/km' -> 4.05, 'R$4,24/km' -> 4.24). Do NOT put this value in fareBRL. 0 if not shown.",
  },
  dynamicBoost: {
    type: "string",
    description: "Dynamic pricing / surge / bonus text if visible (e.g., '+R$ 30,00 incluído', '+R$ 12,00 incluído', '1,8x', 'x1,5', 'x1,4'). Empty string if absent.",
  },
  confidenceNote: {
    type: "string",
    description: "Short note in Brazilian Portuguese explaining what was read (including any extra visible card on 99 'Solicitações' list, stops, or floating bubbles ignored).",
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

const REAL_APP_TRAINING_RULES =
  "REGRAS DE LEITURA TREINADAS EM TELAS REAIS DO BRASIL:\n" +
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
  "2) 99 MOTORISTA — MODELO A: Popup escuro de chamada (ex: 'Plus · Pgto. no app', 'Prioritário'):\n" +
  "   - Valor (fareBRL): número maior em branco (ex: 'R$199,60' -> 199.60). Multiplicador '⚡1,8x' vai em dynamicBoost.\n" +
  "   - PEGADINHAS 99 (NUNCA usar como fareBRL): 'R$2,23 Tarifa base dinâmica incl.' é apenas info da tarifa base; '4,88/km' (às vezes cortado como '88/km' pela bolha flutuante) é R$/km exibido.\n" +
  "   - Passageiro: '★ 4,90 · 482 corridas · Cartão verif.' -> passengerRating='4.90', passengerTrips='482 corridas', paymentBadge='Cartão verif.'.\n" +
  "   - Embarque (ícone verde ↑): '10 min (1,7 km)' -> pickupTimeMin=10, pickupDistanceKm=1.7. Endereços podem começar com 'Viaduto', 'Rua', 'Avenida', 'Alameda', 'Praça'.\n" +
  "   - Destino (ícone laranja ↓): '87 min (39,2 km)' -> tripTimeMin=87, tripDistanceKm=39.2. A 99 usa VÍRGULA decimal.\n" +
  "3) 99 MOTORISTA — MODELO B: Tela de lista '< Solicitações / Escolha uma' (botão amarelo 'Escolher', ex: categoria 'electric-Pro'):\n" +
  "   - Valor (fareBRL): ex: 'R$19,51', 'R$45,40', 'R$35,71'. Dinâmico 'x1,5' ou 'x1,4' vai em dynamicBoost. 'R$4,24/km', 'R$4,11/km', 'R$2,97/km' vão em appDisplayedPerKm.\n" +
  "   - Passageiro: '4,58 · +999 corridas · Perfil Premium' -> passengerRating='4.58', passengerTrips='+999 corridas', paymentBadge='Perfil Premium'.\n" +
  "   - Paradas intermediárias: '1 parada(s)' -> stopsCount=1.\n" +
  "   - Embarque/Destino: formato '(8 min 1,9 km) Rua...' e '(13 min 2,7 km) Alameda...'. Ignore rodapé 'Isso é tudo por enquanto' e filtro 'Km até o embarque'.\n" +
  "   - Se houver 2 ou mais cartões visíveis na lista 'Solicitações', extraia o cartão SUPERIOR completo nos campos principais e resuma brevemente o(s) outro(s) cartão(ões) visível(is) (valor, km total, tempo total, R$/km e R$/h) em confidenceNote.\n" +
  "   - Categorias 99 (normalize EXATAMENTE para): 'Pop', 'Pop Express', 'Plus', '99 Eletric Pro' (ex: 'electric-Pro' / 'Eletric Pro' -> '99 Eletric Pro'; '99Pop' -> 'Pop').\n" +
  "   - Categorias Uber (normalize EXATAMENTE para): 'Uber X', 'Priority', 'Comfort', 'Black', 'Green' (ex: 'UberX' -> 'Uber X'; 'Priority' + 'Exclusivo' -> 'Priority').\n" +
  "4) BOLHAS E SOBREPOSIÇÕES FLUTUANTES (IGNORAR SEMPRE):\n" +
  "   - Bolha preta flutuante 'Uber →', pílula cinza '»', mira azul com número '1', ícones da barra de status (ex: '210 m', '10 m', '99', bateria, relógio) são sobreposições de outros apps/sistema. NUNCA classifique uma tela da 99 como 'Uber' só por causa da bolha flutuante 'Uber →'!\n" +
  "   - Se a bolha sobrepuser parte de um endereço ou símbolo 'R$', leia os dígitos visíveis e o contexto numérico ao redor com precisão.\n" +
  "5) UNIDADES: converta sempre metros para km (ex: 600 m = 0.6). Use ponto decimal nos campos numéricos JSON. Nunca invente valores ausentes (use 0).";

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

      const isTabletSplit = splitMode === "tablet_3";

      const systemInstruction = isTabletSplit
        ? "Você é um leitor OCR especializado em tablets Android com TELA DIVIDIDA EM 3 PARTES (Esquerda = 'left', Centro = 'center', Direita = 'right') executando aplicativos de transporte no Brasil (Uber Driver, 99 Motorista e InDrive). " +
          "Analise cada uma das 3 divisões da tela de forma totalmente independente. Para cada região ('left', 'center', 'right'), identifique qual app está aberto, se há uma oferta/cartão de corrida ativa (hasRideOffer=true) e extraia todos os dados estruturados. " +
          "Se uma das 3 janelas estiver ociosa sem chamada de corrida, marque hasRideOffer=false apenas nessa janela.\n\n" +
          REAL_APP_TRAINING_RULES
        : "Você é um leitor OCR especializado em telas de aplicativos de transporte no Brasil (Uber Driver, 99 Motorista e InDrive). " +
          "Analise a captura de tela com precisão máxima. Se houver um cartão de oferta/chamada de corrida (ou lista 'Solicitações' da 99), defina hasRideOffer=true e extraia todos os valores em Reais (R$), quilômetros (km) e minutos (min). " +
          "Se a tela estiver apenas buscando corridas / mapa ocioso sem oferta, defina hasRideOffer=false.\n\n" +
          REAL_APP_TRAINING_RULES;

      const zoneHint =
        isTabletSplit && zoneApps
          ? ` Dica de configuração do tablet: Esquerda=${zoneApps.left ?? "Uber"}, Centro=${zoneApps.center ?? "99"}, Direita=${zoneApps.right ?? "InDrive"}.`
          : "";

      const promptText = isTabletSplit
        ? `Analise as 3 partes da tela dividida do tablet (left, center, right) seguindo as regras reais da Uber, 99 e InDrive e retorne os dados independentes de cada janela para cálculo de R$/km e R$/hora.${zoneHint}`
        : "Extraia com precisão os dados da chamada de corrida (Uber, 99 ou InDrive) visível nesta foto/print para cálculo de R$/km, R$/hora e lucro líquido. Atenção a durações com horas ('1 h e 3 min' = 63 min), decimais com ponto (Uber) ou vírgula (99), bônus 'incluído', 'Tarifa base dinâmica incl.', 'R$/km' e bolhas flutuantes. Retorne apenas o JSON estruturado.";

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
          schema: isTabletSplit ? TABLET_SPLIT_SCHEMA : RIDE_ANALYSIS_SCHEMA,
        },
        store: false,
      });

      const rawText = interaction.output_text?.trim();
      if (!rawText) {
        res.status(502).json({ error: "Resposta vazia do modelo de leitura de tela." });
        return;
      }

      const parsed = JSON.parse(rawText);
      if (isTabletSplit) {
        res.json({ splitMode: "tablet_3", zones: parsed.zones ?? [] });
      } else {
        res.json({ splitMode: "phone", analysis: parsed });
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
