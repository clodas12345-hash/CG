import {
  Calculator,
  Camera,
  Loader2,
  MonitorPlay,
  StopCircle,
  Upload,
} from 'lucide-react';
import { useCallback, useEffect, useRef, useState } from 'react';
import type {
  DeviceLayoutMode,
  DriverSettings,
  RideApp,
  RideCalculation,
  RideOffer,
  SplitZoneAssignment,
  SplitZoneId,
} from '../types/ride';
import {
  APP_CATEGORIES,
  calculateRideMetrics,
  extractRegion,
} from '../utils/rideCalculator';
import { SemaphoreOverlayCard } from './SemaphoreOverlayCard';

interface ScreenReaderPanelProps {
  settings: DriverSettings;
  pauseOnRideSec: number;
  splitZones: SplitZoneAssignment;
  onRideDetected: (offer: RideOffer, calc: RideCalculation) => void;
}

interface ApiRideAnalysis {
  zoneId?: SplitZoneId;
  hasRideOffer: boolean;
  app: RideApp;
  category: string;
  fareBRL: number;
  pickupDistanceKm: number;
  pickupTimeMin: number;
  tripDistanceKm: number;
  tripTimeMin: number;
  originAddress: string;
  destinationAddress: string;
  passengerRating: string;
  passengerTrips?: string;
  paymentBadge?: string;
  stopsCount?: number;
  appDisplayedPerKm?: number;
  dynamicBoost: string;
  confidenceNote: string;
}

interface ParsedZoneResult {
  zoneId: SplitZoneId;
  offer: RideOffer;
  calc: RideCalculation;
  hasRideOffer: boolean;
  note: string;
}

const ZONE_TITLES: Record<SplitZoneId, string> = {
  left: 'Esquerda (Tela 1)',
  center: 'Centro (Tela 2)',
  right: 'Direita (Tela 3)',
};

export function ScreenReaderPanel({
  settings,
  pauseOnRideSec,
  splitZones,
  onRideDetected,
}: ScreenReaderPanelProps) {
  const [readerMode, setReaderMode] = useState<DeviceLayoutMode>('tablet_3');
  const [previewUrl, setPreviewUrl] = useState<string | null>(null);
  const [isAnalyzing, setIsAnalyzing] = useState(false);
  const [errorMessage, setErrorMessage] = useState<string | null>(null);

  const [singleResult, setSingleResult] = useState<{
    offer: RideOffer;
    calc: RideCalculation;
    hasRideOffer: boolean;
    note: string;
  } | null>(null);

  const [tabletResults, setTabletResults] = useState<ParsedZoneResult[] | null>(
    null
  );

  // Live screen capture state
  const [isCapturing, setIsCapturing] = useState(false);
  const [captureIntervalSec, setCaptureIntervalSec] = useState(5);
  const [capturePausedSec, setCapturePausedSec] = useState(0);
  const videoRef = useRef<HTMLVideoElement>(null);
  const streamRef = useRef<MediaStream | null>(null);
  const fileInputRef = useRef<HTMLInputElement>(null);

  // Manual quick calculator state
  const [manualApp, setManualApp] = useState<Exclude<RideApp, 'Outro'>>('Uber');
  const [manualCategory, setManualCategory] = useState('Uber X');
  const [manualRating, setManualRating] = useState('4.90');
  const [manualOrigin, setManualOrigin] = useState('');
  const [manualDest, setManualDest] = useState('');
  const [manualFare, setManualFare] = useState('22.50');
  const [manualPickupKm, setManualPickupKm] = useState('1.1');
  const [manualPickupMin, setManualPickupMin] = useState('4');
  const [manualTripKm, setManualTripKm] = useState('7.4');
  const [manualTripMin, setManualTripMin] = useState('18');

  const buildOfferFromApi = (
    parsed: ApiRideAnalysis,
    source: 'ai_screenshot' | 'ai_live_capture',
    zoneId?: SplitZoneId
  ): RideOffer => {
    const origin = parsed.originAddress || 'Origem não informada';
    const dest = parsed.destinationAddress || 'Destino não informado';
    return {
      id: `ai_${zoneId ?? 'single'}_${Date.now()}_${Math.random().toString(36).slice(2, 6)}`,
      app: parsed.app || 'Outro',
      category: parsed.category || 'Padrão',
      fareBRL: Number(parsed.fareBRL) || 0,
      pickupDistanceKm: Number(parsed.pickupDistanceKm) || 0,
      pickupTimeMin: Number(parsed.pickupTimeMin) || 0,
      tripDistanceKm: Number(parsed.tripDistanceKm) || 0,
      tripTimeMin: Number(parsed.tripTimeMin) || 0,
      originAddress: origin,
      destinationAddress: dest,
      originRegion: extractRegion(origin),
      destinationRegion: extractRegion(dest),
      passengerRating: parsed.passengerRating || '—',
      passengerTrips: parsed.passengerTrips || '',
      paymentBadge: parsed.paymentBadge || '',
      stopsCount: Number(parsed.stopsCount) || 0,
      appDisplayedPerKm: Number(parsed.appDisplayedPerKm) || 0,
      dynamicBoost: parsed.dynamicBoost || '',
      source,
      zoneId,
      confidenceNote: parsed.confidenceNote,
      timestamp: Date.now(),
    };
  };

  const analyzeImageBase64 = useCallback(
    async (
      base64DataUrl: string,
      mimeType: string,
      source: 'ai_screenshot' | 'ai_live_capture'
    ) => {
      setIsAnalyzing(true);
      setErrorMessage(null);
      try {
        const isSplitMode = readerMode === 'tablet_3' || readerMode === 'split_2';
        const response = await fetch('/api/analyze-ride', {
          method: 'POST',
          headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify({
            imageBase64: base64DataUrl,
            mimeType,
            splitMode: readerMode,
            zoneApps: isSplitMode
              ? readerMode === 'split_2'
                ? { left: splitZones.left, right: splitZones.right }
                : splitZones
              : undefined,
          }),
        });
        const data = await response.json();
        if (!response.ok) {
          throw new Error(data?.error || 'Falha ao ler a tela via servidor.');
        }

        if (
          (data.splitMode === 'tablet_3' || data.splitMode === 'split_2') &&
          Array.isArray(data.zones)
        ) {
          const ordered: SplitZoneId[] =
            data.splitMode === 'split_2' ? ['left', 'right'] : ['left', 'center', 'right'];
          const parsedZones: ParsedZoneResult[] = ordered.map((zId) => {
            const found = (data.zones as ApiRideAnalysis[]).find(
              (z) => z.zoneId === zId
            ) ?? {
              zoneId: zId,
              hasRideOffer: false,
              app: splitZones[zId],
              category: 'Padrão',
              fareBRL: 0,
              pickupDistanceKm: 0,
              pickupTimeMin: 0,
              tripDistanceKm: 0,
              tripTimeMin: 0,
              originAddress: '',
              destinationAddress: '',
              passengerRating: '',
              passengerTrips: '',
              paymentBadge: '',
              stopsCount: 0,
              appDisplayedPerKm: 0,
              dynamicBoost: '',
              confidenceNote: 'Nenhuma oferta identificada nesta divisão.',
            };
            const offer = buildOfferFromApi(found, source, zId);
            const calc = calculateRideMetrics(offer, settings);
            return {
              zoneId: zId,
              offer,
              calc,
              hasRideOffer: Boolean(found.hasRideOffer && found.app !== 'Waze' && offer.fareBRL > 0),
              note: found.confidenceNote,
            };
          });

          setTabletResults(parsedZones);
          setSingleResult(null);

          let anyDetected = false;
          for (const z of parsedZones) {
            if (z.hasRideOffer) {
              anyDetected = true;
              onRideDetected(z.offer, z.calc);
            }
          }
          if (anyDetected && source === 'ai_live_capture') {
            setCapturePausedSec(pauseOnRideSec);
          }
        } else {
          const parsed = data.analysis as ApiRideAnalysis;
          const offer = buildOfferFromApi(parsed, source);
          const calc = calculateRideMetrics(offer, settings);
          setSingleResult({
            offer,
            calc,
            hasRideOffer: Boolean(parsed.hasRideOffer && parsed.app !== 'Waze' && offer.fareBRL > 0),
            note: parsed.confidenceNote,
          });
          setTabletResults(null);

          if (parsed.hasRideOffer && parsed.app !== 'Waze' && offer.fareBRL > 0) {
            onRideDetected(offer, calc);
            if (source === 'ai_live_capture') {
              setCapturePausedSec(pauseOnRideSec);
            }
          }
        }
      } catch (err: unknown) {
        const msg =
          err instanceof Error ? err.message : 'Erro desconhecido ao ler tela.';
        setErrorMessage(msg);
      } finally {
        setIsAnalyzing(false);
      }
    },
    [onRideDetected, pauseOnRideSec, readerMode, settings, splitZones]
  );

  const handleFileSelected = useCallback(
    (file: File) => {
      if (!file.type.startsWith('image/')) {
        setErrorMessage('Selecione um arquivo de imagem (PNG, JPG ou WebP).');
        return;
      }
      const reader = new FileReader();
      reader.onload = () => {
        const dataUrl = reader.result as string;
        setPreviewUrl(dataUrl);
        void analyzeImageBase64(dataUrl, file.type, 'ai_screenshot');
      };
      reader.readAsDataURL(file);
    },
    [analyzeImageBase64]
  );

  useEffect(() => {
    const onPaste = (event: ClipboardEvent) => {
      const items = event.clipboardData?.items;
      if (!items) return;
      for (const item of items) {
        if (item.type.startsWith('image/')) {
          const file = item.getAsFile();
          if (file) {
            handleFileSelected(file);
            break;
          }
        }
      }
    };
    window.addEventListener('paste', onPaste);
    return () => window.removeEventListener('paste', onPaste);
  }, [handleFileSelected]);

  const stopLiveCapture = useCallback(() => {
    if (streamRef.current) {
      streamRef.current.getTracks().forEach((t) => t.stop());
      streamRef.current = null;
    }
    if (videoRef.current) {
      videoRef.current.srcObject = null;
    }
    setIsCapturing(false);
    setCapturePausedSec(0);
  }, []);

  const startLiveCapture = async () => {
    setErrorMessage(null);
    if (!navigator.mediaDevices?.getDisplayMedia) {
      setErrorMessage(
        'Seu navegador não suporta captura de tela ao vivo (getDisplayMedia). Use o envio de print ao lado.'
      );
      return;
    }
    try {
      const stream = await navigator.mediaDevices.getDisplayMedia({
        video: { frameRate: 5 },
        audio: false,
      });
      streamRef.current = stream;
      if (videoRef.current) {
        videoRef.current.srcObject = stream;
      }
      stream.getVideoTracks()[0]?.addEventListener('ended', () => {
        stopLiveCapture();
      });
      setIsCapturing(true);
    } catch (err: unknown) {
      const msg =
        err instanceof Error
          ? err.message
          : 'Permissão de captura de tela cancelada.';
      setErrorMessage(msg);
    }
  };

  useEffect(() => {
    if (capturePausedSec <= 0) return;
    const timer = window.setInterval(() => {
      setCapturePausedSec((prev) => Math.max(0, prev - 1));
    }, 1000);
    return () => window.clearInterval(timer);
  }, [capturePausedSec]);

  useEffect(() => {
    if (!isCapturing || capturePausedSec > 0) return;
    const timer = window.setInterval(() => {
      const video = videoRef.current;
      if (!video || video.readyState < 2 || isAnalyzing) return;
      const canvas = document.createElement('canvas');
      const maxWidth =
        readerMode === 'tablet_3' ? 1400 : readerMode === 'split_2' ? 1200 : readerMode === 'tablet_1' ? 1100 : 960;
      const scale = Math.min(1, maxWidth / (video.videoWidth || maxWidth));
      canvas.width = Math.round((video.videoWidth || 1280) * scale);
      canvas.height = Math.round((video.videoHeight || 800) * scale);
      const ctx = canvas.getContext('2d');
      if (!ctx) return;
      ctx.drawImage(video, 0, 0, canvas.width, canvas.height);
      const dataUrl = canvas.toDataURL('image/jpeg', 0.82);
      setPreviewUrl(dataUrl);
      void analyzeImageBase64(dataUrl, 'image/jpeg', 'ai_live_capture');
    }, captureIntervalSec * 1000);

    return () => window.clearInterval(timer);
  }, [
    isCapturing,
    capturePausedSec,
    captureIntervalSec,
    isAnalyzing,
    analyzeImageBase64,
    readerMode,
  ]);

  useEffect(() => {
    return () => {
      if (streamRef.current) {
        streamRef.current.getTracks().forEach((t) => t.stop());
      }
    };
  }, []);

  const manualOriginText = manualOrigin.trim() || 'Entrada manual';
  const manualDestText = manualDest.trim() || 'Simulação rápida';
  const manualOffer: RideOffer = {
    id: 'manual_preview',
    app: manualApp,
    category: manualCategory,
    fareBRL: Number(manualFare) || 0,
    pickupDistanceKm: Number(manualPickupKm) || 0,
    pickupTimeMin: Number(manualPickupMin) || 0,
    tripDistanceKm: Number(manualTripKm) || 0,
    tripTimeMin: Number(manualTripMin) || 0,
    originAddress: manualOriginText,
    destinationAddress: manualDestText,
    originRegion: extractRegion(manualOriginText),
    destinationRegion: extractRegion(manualDestText),
    passengerRating: manualRating.trim() || '—',
    dynamicBoost: '',
    source: 'manual',
    timestamp: Date.now(),
  };
  const manualCalc = calculateRideMetrics(manualOffer, settings);

  return (
    <div className="grid grid-cols-1 lg:grid-cols-12 gap-6 items-start">
      {/* Left 8 cols: AI Screenshot & Live Window Capture (Single or 3-Split Tablet) */}
      <div className="lg:col-span-8 space-y-6">
        <section className="rounded-2xl border border-slate-200 dark:border-slate-800 bg-white dark:bg-slate-900 p-5 space-y-4">
          <div className="flex flex-wrap items-center justify-between gap-3">
            <div>
              <h2 className="text-lg font-semibold text-slate-900 dark:text-white">
                Leitor de Tela por IA (Celular ou Tablet)
              </h2>
              <p className="text-xs text-slate-500 dark:text-slate-400 mt-0.5">
                Analisa automaticamente tela única (celular ou tablet), dividida em 2 ou em 3 janelas ao mesmo tempo.
              </p>
            </div>

            {/* Single / 2-Split / 3-Split Mode Selector */}
            <div className="inline-flex flex-wrap p-1 rounded-xl bg-slate-100 dark:bg-slate-800 gap-0.5">
              {(
                [
                  { id: 'tablet_3', label: '3 Telas' },
                  { id: 'split_2', label: '2 Telas' },
                  { id: 'tablet_1', label: 'Tablet 1' },
                  { id: 'phone', label: 'Celular 1' },
                ] as Array<{ id: DeviceLayoutMode; label: string }>
              ).map((opt) => (
                <button
                  key={opt.id}
                  type="button"
                  onClick={() => setReaderMode(opt.id)}
                  className={`px-3 py-1.5 rounded-lg text-xs font-semibold transition-colors whitespace-nowrap ${
                    readerMode === opt.id
                      ? 'bg-white dark:bg-slate-900 text-slate-900 dark:text-white shadow-sm'
                      : 'text-slate-600 dark:text-slate-400'
                  }`}
                >
                  {opt.label}
                </button>
              ))}
            </div>
          </div>

          {/* Action Buttons */}
          <div className="flex flex-wrap items-center justify-between gap-3">
            {readerMode === 'tablet_3' ? (
              <p className="text-xs text-slate-600 dark:text-slate-400">
                Ordem esperada: <strong className="text-slate-900 dark:text-white">{splitZones.left}</strong> ·{' '}
                <strong className="text-slate-900 dark:text-white">{splitZones.center}</strong> ·{' '}
                <strong className="text-slate-900 dark:text-white">{splitZones.right}</strong>
              </p>
            ) : readerMode === 'split_2' ? (
              <p className="text-xs text-slate-600 dark:text-slate-400">
                Ordem esperada (lado a lado ou topo/base):{' '}
                <strong className="text-slate-900 dark:text-white">{splitZones.left}</strong> ·{' '}
                <strong className="text-slate-900 dark:text-white">{splitZones.right}</strong>
              </p>
            ) : (
              <span className="text-xs text-slate-500 dark:text-slate-400">
                Identificação automática de Uber, 99 ou InDrive ({readerMode === 'tablet_1' ? 'tablet tela inteira' : 'celular tela inteira'})
              </span>
            )}

            <div className="flex items-center gap-2">
              <input
                ref={fileInputRef}
                type="file"
                accept="image/*"
                className="hidden"
                onChange={(e) => {
                  const file = e.target.files?.[0];
                  if (file) handleFileSelected(file);
                }}
              />
              <button
                type="button"
                onClick={() => fileInputRef.current?.click()}
                disabled={isAnalyzing}
                className="px-3.5 py-2 rounded-xl text-xs font-semibold bg-slate-900 text-white hover:bg-slate-800 dark:bg-slate-100 dark:text-slate-950 dark:hover:bg-white inline-flex items-center gap-1.5 transition-colors disabled:opacity-60 min-h-[40px]"
              >
                <Upload className="w-4 h-4" />
                Enviar Print
              </button>

              {!isCapturing ? (
                <button
                  type="button"
                  onClick={startLiveCapture}
                  className="px-3.5 py-2 rounded-xl text-xs font-semibold bg-emerald-600 hover:bg-emerald-500 text-white inline-flex items-center gap-1.5 transition-colors min-h-[40px]"
                >
                  <MonitorPlay className="w-4 h-4" />
                  Capturar Tablet ao Vivo
                </button>
              ) : (
                <button
                  type="button"
                  onClick={stopLiveCapture}
                  className="px-3.5 py-2 rounded-xl text-xs font-semibold bg-rose-600 hover:bg-rose-500 text-white inline-flex items-center gap-1.5 transition-colors min-h-[40px]"
                >
                  <StopCircle className="w-4 h-4" />
                  Parar Captura
                </button>
              )}
            </div>
          </div>

          {/* Live Capture Interval + Pause Indicator */}
          {isCapturing && (
            <div className="rounded-xl border border-slate-200 dark:border-slate-800 bg-slate-50 dark:bg-slate-950 p-3 flex flex-wrap items-center justify-between gap-3 text-xs">
              <span className="font-medium text-slate-700 dark:text-slate-200">
                {capturePausedSec > 0
                  ? `Corrida detectada — leitura pausada por ${capturePausedSec}s`
                  : `Lendo ${
                      readerMode === 'tablet_3'
                        ? 'as 3 divisões'
                        : readerMode === 'split_2'
                          ? 'as 2 divisões'
                          : 'a tela'
                    } a cada ${captureIntervalSec}s`}
              </span>
              <div className="flex items-center gap-2">
                <label className="text-slate-500 dark:text-slate-400">
                  Frequência:
                </label>
                <select
                  value={captureIntervalSec}
                  onChange={(e) => setCaptureIntervalSec(Number(e.target.value))}
                  className="rounded-lg border border-slate-200 dark:border-slate-700 bg-white dark:bg-slate-900 px-2 py-1 text-xs font-mono tabular-nums"
                >
                  <option value={3}>3s</option>
                  <option value={5}>5s</option>
                  <option value={8}>8s</option>
                  <option value={12}>12s</option>
                </select>
              </div>
            </div>
          )}

          {errorMessage && (
            <div
              role="alert"
              className="rounded-xl border border-rose-500/40 bg-rose-500/10 px-4 py-3 text-xs text-rose-700 dark:text-rose-300"
            >
              {errorMessage}
            </div>
          )}

          {/* Video stream / Preview */}
          <div className="rounded-2xl border border-dashed border-slate-300 dark:border-slate-700 bg-slate-50 dark:bg-slate-950 min-h-[260px] flex flex-col items-center justify-center p-4 relative overflow-hidden">
            <video
              ref={videoRef}
              autoPlay
              muted
              playsInline
              className={
                isCapturing
                  ? 'max-h-[340px] w-auto rounded-xl border border-slate-800'
                  : 'hidden'
              }
            />

            {!isCapturing && previewUrl && (
              <img
                src={previewUrl}
                alt="Captura da tela dividida do tablet"
                referrerPolicy="no-referrer"
                className="max-h-[340px] w-auto rounded-xl border border-slate-200 dark:border-slate-800 object-contain"
              />
            )}

            {!isCapturing && !previewUrl && (
              <div className="text-center max-w-md space-y-2.5">
                <div className="w-11 h-11 rounded-xl bg-slate-200/80 dark:bg-slate-800 mx-auto flex items-center justify-center text-slate-600 dark:text-slate-300">
                  <Camera className="w-5 h-5" />
                </div>
                <p className="text-sm font-medium text-slate-800 dark:text-slate-200">
                  Cole um print do tablet (Ctrl+V) ou clique em Enviar Print
                </p>
                <p className="text-xs text-slate-500 dark:text-slate-400">
                  Nos modos Dividida em 2 ou 3 Telas, a IA lê cada janela separadamente e gera cálculos independentes de R$/km e R$/hora.
                </p>
              </div>
            )}

            {isAnalyzing && (
              <div className="absolute inset-0 bg-slate-950/60 backdrop-blur-[1px] flex items-center justify-center gap-2.5 text-sm font-medium text-white">
                <Loader2 className="w-5 h-5 animate-spin text-emerald-400" />
                <span>
                  {readerMode === 'tablet_3'
                    ? 'Analisando as 3 divisões da tela...'
                    : readerMode === 'split_2'
                      ? 'Analisando as 2 divisões da tela...'
                      : 'Lendo dados da corrida na tela...'}
                </span>
              </div>
            )}
          </div>

          {/* 2- or 3-Column Split Results */}
          {tabletResults && (
            <div
              className={`grid grid-cols-1 gap-4 pt-2 ${
                tabletResults.length === 2 ? 'md:grid-cols-2' : 'md:grid-cols-3'
              }`}
            >
              {tabletResults.map((z) => (
                <div
                  key={z.zoneId}
                  className="rounded-xl border border-slate-200 dark:border-slate-800 bg-slate-50 dark:bg-slate-950 p-3 space-y-2.5"
                >
                  <div className="flex items-center justify-between text-xs font-semibold text-slate-800 dark:text-slate-200">
                    <span>
                      {tabletResults.length === 2
                        ? z.zoneId === 'left'
                          ? 'Esquerda / Superior'
                          : 'Direita / Inferior'
                        : ZONE_TITLES[z.zoneId]}
                    </span>
                    <span className="font-mono text-slate-500 dark:text-slate-400">
                      {z.offer.app}
                    </span>
                  </div>

                  {z.hasRideOffer ? (
                    <>
                      <SemaphoreOverlayCard
                        offer={z.offer}
                        calc={z.calc}
                        compact
                      />
                      <p className="text-[11px] text-slate-600 dark:text-slate-400 leading-snug">
                        {z.offer.originAddress} → {z.offer.destinationAddress}
                      </p>
                    </>
                  ) : (
                    <div className="rounded-xl border border-slate-200 dark:border-slate-800 bg-white dark:bg-slate-900 p-3 text-xs text-slate-500 dark:text-slate-400">
                      <p className="font-medium text-slate-700 dark:text-slate-300 mb-1">
                        Sem corrida aberta nesta parte
                      </p>
                      <p>{z.note}</p>
                    </div>
                  )}
                </div>
              ))}
            </div>
          )}

          {/* Single Screen Extraction Result */}
          {singleResult && (
            <div className="space-y-3 pt-2">
              {!singleResult.hasRideOffer ? (
                <div className="rounded-xl border border-slate-200 dark:border-slate-800 bg-slate-50 dark:bg-slate-950 p-4 text-xs text-slate-600 dark:text-slate-300">
                  <p className="font-semibold text-slate-900 dark:text-white mb-1">
                    Nenhuma oferta de corrida aberta detectada
                  </p>
                  <p>{singleResult.note}</p>
                </div>
              ) : (
                <div className="space-y-3">
                  <SemaphoreOverlayCard
                    offer={singleResult.offer}
                    calc={singleResult.calc}
                  />
                  <div className="rounded-xl border border-slate-200 dark:border-slate-800 bg-slate-50 dark:bg-slate-950 p-3.5 text-xs space-y-1">
                    <p className="text-slate-700 dark:text-slate-200">
                      <span className="text-slate-500 dark:text-slate-400">Embarque:</span>{' '}
                      {singleResult.offer.originAddress} ({singleResult.offer.pickupDistanceKm} km · {singleResult.offer.pickupTimeMin} min)
                    </p>
                    <p className="text-slate-700 dark:text-slate-200">
                      <span className="text-slate-500 dark:text-slate-400">Destino:</span>{' '}
                      {singleResult.offer.destinationAddress} ({singleResult.offer.tripDistanceKm} km · {singleResult.offer.tripTimeMin} min)
                    </p>
                    {(singleResult.offer.passengerTrips ||
                      singleResult.offer.paymentBadge ||
                      (singleResult.offer.stopsCount ?? 0) > 0 ||
                      (singleResult.offer.appDisplayedPerKm ?? 0) > 0) && (
                      <p className="text-slate-600 dark:text-slate-300 pt-0.5">
                        {[
                          singleResult.offer.passengerRating &&
                          singleResult.offer.passengerRating !== '—'
                            ? `Nota ${singleResult.offer.passengerRating}`
                            : null,
                          singleResult.offer.passengerTrips || null,
                          singleResult.offer.paymentBadge || null,
                          (singleResult.offer.stopsCount ?? 0) > 0
                            ? `${singleResult.offer.stopsCount} parada(s)`
                            : null,
                          (singleResult.offer.appDisplayedPerKm ?? 0) > 0
                            ? `App exibiu R$ ${singleResult.offer.appDisplayedPerKm!.toFixed(2).replace('.', ',')}/km`
                            : null,
                        ]
                          .filter(Boolean)
                          .join(' · ')}
                      </p>
                    )}
                    {singleResult.note && (
                      <p className="text-slate-500 dark:text-slate-400 pt-1">
                        {singleResult.note}
                      </p>
                    )}
                  </div>
                </div>
              )}
            </div>
          )}
        </section>
      </div>

      {/* Right 4 cols: Manual Quick Calculator */}
      <div className="lg:col-span-4 space-y-6">
        <section className="rounded-2xl border border-slate-200 dark:border-slate-800 bg-white dark:bg-slate-900 p-5 space-y-4">
          <div className="flex items-center gap-2">
            <Calculator className="w-4 h-4 text-emerald-500" />
            <h2 className="text-base font-semibold text-slate-900 dark:text-white">
              Calculadora Manual Rápida
            </h2>
          </div>

          <div className="grid grid-cols-3 gap-2">
            {(['Uber', '99', 'InDrive'] as const).map((app) => (
              <button
                key={app}
                type="button"
                onClick={() => {
                  setManualApp(app);
                  setManualCategory(APP_CATEGORIES[app][0]);
                }}
                className={`py-2 rounded-xl text-xs font-semibold border transition-colors ${
                  manualApp === app
                    ? 'border-emerald-600 bg-emerald-600/10 text-emerald-700 dark:text-emerald-300'
                    : 'border-slate-200 dark:border-slate-700 text-slate-600 dark:text-slate-400'
                }`}
              >
                {app}
              </button>
            ))}
          </div>

          <div className="grid grid-cols-2 gap-3">
            <div>
              <label className="block text-xs text-slate-600 dark:text-slate-400 mb-1">
                Categoria
              </label>
              <select
                value={manualCategory}
                onChange={(e) => setManualCategory(e.target.value)}
                className="w-full rounded-xl border border-slate-200 dark:border-slate-700 bg-slate-50 dark:bg-slate-950 px-2.5 py-2 text-xs font-semibold text-slate-900 dark:text-white"
              >
                {APP_CATEGORIES[manualApp].map((cat) => (
                  <option key={cat} value={cat}>
                    {cat}
                  </option>
                ))}
              </select>
            </div>

            <div>
              <label className="block text-xs text-slate-600 dark:text-slate-400 mb-1">
                Nota do passageiro
              </label>
              <input
                type="text"
                inputMode="decimal"
                placeholder="Ex: 4.90"
                value={manualRating}
                onChange={(e) => setManualRating(e.target.value)}
                className="w-full rounded-xl border border-slate-200 dark:border-slate-700 bg-slate-50 dark:bg-slate-950 px-3 py-2 text-xs font-mono tabular-nums text-slate-900 dark:text-white"
              />
            </div>

            <div className="col-span-2">
              <label className="block text-xs text-slate-600 dark:text-slate-400 mb-1">
                Endereço de partida (opcional)
              </label>
              <input
                type="text"
                placeholder="Ex: Av. Paulista, 1374, São Paulo"
                value={manualOrigin}
                onChange={(e) => setManualOrigin(e.target.value)}
                className="w-full rounded-xl border border-slate-200 dark:border-slate-700 bg-slate-50 dark:bg-slate-950 px-3 py-2 text-xs text-slate-900 dark:text-white"
              />
            </div>

            <div className="col-span-2">
              <label className="block text-xs text-slate-600 dark:text-slate-400 mb-1">
                Endereço de destino (opcional)
              </label>
              <input
                type="text"
                placeholder="Ex: Rua Funchal, 418, Vila Olímpia"
                value={manualDest}
                onChange={(e) => setManualDest(e.target.value)}
                className="w-full rounded-xl border border-slate-200 dark:border-slate-700 bg-slate-50 dark:bg-slate-950 px-3 py-2 text-xs text-slate-900 dark:text-white"
              />
            </div>

            <div className="col-span-2">
              <label className="block text-xs text-slate-600 dark:text-slate-400 mb-1">
                Valor da corrida na tela (R$)
              </label>
              <input
                type="number"
                step="0.5"
                min="0"
                value={manualFare}
                onChange={(e) => setManualFare(e.target.value)}
                className="w-full rounded-xl border border-slate-200 dark:border-slate-700 bg-slate-50 dark:bg-slate-950 px-3 py-2 text-base font-mono tabular-nums font-semibold text-slate-900 dark:text-white"
              />
            </div>

            <div>
              <label className="block text-xs text-slate-600 dark:text-slate-400 mb-1">
                Km até embarque
              </label>
              <input
                type="number"
                step="0.1"
                min="0"
                value={manualPickupKm}
                onChange={(e) => setManualPickupKm(e.target.value)}
                className="w-full rounded-xl border border-slate-200 dark:border-slate-700 bg-slate-50 dark:bg-slate-950 px-3 py-2 text-sm font-mono tabular-nums text-slate-900 dark:text-white"
              />
            </div>

            <div>
              <label className="block text-xs text-slate-600 dark:text-slate-400 mb-1">
                Min até embarque
              </label>
              <input
                type="number"
                step="1"
                min="0"
                value={manualPickupMin}
                onChange={(e) => setManualPickupMin(e.target.value)}
                className="w-full rounded-xl border border-slate-200 dark:border-slate-700 bg-slate-50 dark:bg-slate-950 px-3 py-2 text-sm font-mono tabular-nums text-slate-900 dark:text-white"
              />
            </div>

            <div>
              <label className="block text-xs text-slate-600 dark:text-slate-400 mb-1">
                Km da viagem
              </label>
              <input
                type="number"
                step="0.1"
                min="0"
                value={manualTripKm}
                onChange={(e) => setManualTripKm(e.target.value)}
                className="w-full rounded-xl border border-slate-200 dark:border-slate-700 bg-slate-50 dark:bg-slate-950 px-3 py-2 text-sm font-mono tabular-nums text-slate-900 dark:text-white"
              />
            </div>

            <div>
              <label className="block text-xs text-slate-600 dark:text-slate-400 mb-1">
                Min da viagem
              </label>
              <input
                type="number"
                step="1"
                min="0"
                value={manualTripMin}
                onChange={(e) => setManualTripMin(e.target.value)}
                className="w-full rounded-xl border border-slate-200 dark:border-slate-700 bg-slate-50 dark:bg-slate-950 px-3 py-2 text-sm font-mono tabular-nums text-slate-900 dark:text-white"
              />
            </div>
          </div>

          <SemaphoreOverlayCard offer={manualOffer} calc={manualCalc} />

          <button
            type="button"
            onClick={() =>
              onRideDetected(
                { ...manualOffer, id: `man_${Date.now()}`, timestamp: Date.now() },
                manualCalc
              )
            }
            className="w-full min-h-[44px] rounded-xl bg-slate-900 hover:bg-slate-800 dark:bg-slate-100 dark:hover:bg-white text-white dark:text-slate-950 text-xs font-semibold transition-colors"
          >
            Salvar Cálculo no Histórico
          </button>
        </section>
      </div>
    </div>
  );
}
