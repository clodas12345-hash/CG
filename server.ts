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
    description: "Ride category if visible (e.g., UberX, 99Pop, Comfort, InDrive Carro).",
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
    description: "Passenger rating if visible (e.g., '4.92'). Empty string if absent.",
  },
  dynamicBoost: {
    type: "string",
    description: "Dynamic pricing / surge / extra bonus text if visible (e.g., '+R$ 4,50' or '1.4x').",
  },
  confidenceNote: {
    type: "string",
    description: "Short note in Brazilian Portuguese explaining what was read in this screen/pane.",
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
          "Analise cada uma das 3 divisões da tela de forma totalmente independente. Para cada região ('left', 'center', 'right'), identifique qual app está aberto, se há uma oferta/cartão de corrida ativa (hasRideOffer=true) e extraia o valor em R$, distância até embarque (km e min), distância da corrida (km e min) e endereços. " +
          "Converta metros para km (ex: 600 m = 0.6). Se uma das 3 janelas estiver ociosa sem chamada de corrida, marque hasRideOffer=false apenas nessa janela."
        : "Você é um leitor OCR especializado em telas de aplicativos de transporte no Brasil (Uber Driver, 99 Motorista e InDrive). " +
          "Analise a captura de tela com precisão. Se houver um cartão de oferta/chamada de corrida na tela, defina hasRideOffer=true e extraia todos os valores numéricos em Reais (R$), quilômetros (km) e minutos (min). " +
          "Se valores vierem em metros (ex: 600 m), converta para km (0.6). Se a tela estiver apenas buscando corridas / mapa ocioso sem oferta de corrida, defina hasRideOffer=false.";

      const zoneHint =
        isTabletSplit && zoneApps
          ? ` Dica de configuração do tablet: Esquerda=${zoneApps.left ?? "Uber"}, Centro=${zoneApps.center ?? "99"}, Direita=${zoneApps.right ?? "InDrive"}.`
          : "";

      const promptText = isTabletSplit
        ? `Analise as 3 partes da tela dividida do tablet (left, center, right) e retorne os dados independentes de cada janela para cálculo de R$/km e R$/hora.${zoneHint}`
        : "Extraia os dados da chamada de corrida (Uber, 99 ou InDrive) visível nesta tela para cálculo de R$/km e R$/hora. Retorne apenas o JSON estruturado.";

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
    console.log(`Giro Certo server listening on http://0.0.0.0:${PORT}`);
  });
}

startServer();
