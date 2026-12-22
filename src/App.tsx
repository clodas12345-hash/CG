import {
  Activity,
  Flame,
  History,
  Moon,
  ScanText,
  Settings,
  Smartphone,
  Sun,
  Tablet,
} from 'lucide-react';
import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { AboutGiroCertoModal } from './components/AboutGiroCertoModal';
import { AndroidBlueprintPanel } from './components/AndroidBlueprintPanel';
import { AutomationSettingsPanel } from './components/AutomationSettingsPanel';
import { DeviceSettingsModal } from './components/DeviceSettingsModal';
import {
  DriverPhoneSimulator,
  type GestureEffect,
} from './components/DriverPhoneSimulator';
import { HeatmapPanel } from './components/HeatmapPanel';
import { RideHistoryPanel } from './components/RideHistoryPanel';
import { ScreenReaderPanel } from './components/ScreenReaderPanel';
import { TabletSplitSimulator } from './components/TabletSplitSimulator';
import type {
  AnalyzedRideRecord,
  AutoAcceptConfig,
  AutomationConfig,
  DeviceLayoutMode,
  DriverSettings,
  RideApp,
  RideCalculation,
  RideOffer,
  SplitZoneId,
} from './types/ride';
import { DEFAULT_AUTO_ACCEPT_CONFIG } from './types/ride';
import {
  calculateRideMetrics,
  createSimulatedRide,
  DEFAULT_DRIVER_SETTINGS,
  formatBRL,
} from './utils/rideCalculator';
import { sanitizePreferredHexKeys } from './utils/spHexGrid';

type WorkspaceTab = 'simulator' | 'ocr' | 'history' | 'heatmap' | 'android';

const STORAGE_SETTINGS_KEY = 'rotalucro_settings_v1';
const STORAGE_HISTORY_KEY = 'rotalucro_history_v1';
const STORAGE_THEME_KEY = 'rotalucro_theme_v1';
const STORAGE_AUTO_ACCEPT_KEY = 'rotalucro_auto_accept_v1';

const DEFAULT_AUTOMATION: AutomationConfig = {
  enabled: false,
  mode: 'alternate',
  intervalSec: 3,
  pauseOnRideSec: 10,
  pauseOnTouchSec: 10,
  tapXPercent: 50,
  tapYPercent: 58,
  autoSimulateRides: true,
  activeClickerZone: 'left',
  pauseTriggerScope: 'any_zone',
  splitZones: {
    left: '99',
    center: 'Waze',
    right: 'Uber',
  },
};

function loadInitialSettings(): DriverSettings {
  try {
    const raw = localStorage.getItem(STORAGE_SETTINGS_KEY);
    if (!raw) return DEFAULT_DRIVER_SETTINGS;
    return { ...DEFAULT_DRIVER_SETTINGS, ...JSON.parse(raw) };
  } catch {
    return DEFAULT_DRIVER_SETTINGS;
  }
}

function loadInitialHistory(): AnalyzedRideRecord[] {
  try {
    const raw = localStorage.getItem(STORAGE_HISTORY_KEY);
    if (!raw) return [];
    const parsed = JSON.parse(raw);
    return Array.isArray(parsed) ? parsed : [];
  } catch {
    return [];
  }
}

export default function App() {
  const [activeTab, setActiveTab] = useState<WorkspaceTab>('simulator');
  const [deviceLayout, setDeviceLayout] = useState<DeviceLayoutMode>('tablet_3');
  const [isDark, setIsDark] = useState<boolean>(() => {
    try {
      return localStorage.getItem(STORAGE_THEME_KEY) !== 'light';
    } catch {
      return true;
    }
  });

  const [settings, setSettings] = useState<DriverSettings>(loadInitialSettings);
  const [autoAcceptConfig, setAutoAcceptConfig] = useState<AutoAcceptConfig>(() => {
    try {
      const raw = localStorage.getItem(STORAGE_AUTO_ACCEPT_KEY);
      if (!raw) return DEFAULT_AUTO_ACCEPT_CONFIG;
      const parsed = JSON.parse(raw);
      const timeRe = /^\d{2}:\d{2}$/;
      return {
        ...DEFAULT_AUTO_ACCEPT_CONFIG,
        ...parsed,
        scheduleEnabled: Boolean(parsed?.scheduleEnabled),
        scheduleStart:
          typeof parsed?.scheduleStart === 'string' && timeRe.test(parsed.scheduleStart)
            ? parsed.scheduleStart
            : DEFAULT_AUTO_ACCEPT_CONFIG.scheduleStart,
        scheduleEnd:
          typeof parsed?.scheduleEnd === 'string' && timeRe.test(parsed.scheduleEnd)
            ? parsed.scheduleEnd
            : DEFAULT_AUTO_ACCEPT_CONFIG.scheduleEnd,
        scheduleRegionOnly: Boolean(parsed?.scheduleRegionOnly),
        apps: { ...DEFAULT_AUTO_ACCEPT_CONFIG.apps, ...(parsed?.apps ?? {}) },
        preferredHexKeys: Array.isArray(parsed?.preferredHexKeys)
          ? sanitizePreferredHexKeys(parsed.preferredHexKeys)
          : [],
      };
    } catch {
      return DEFAULT_AUTO_ACCEPT_CONFIG;
    }
  });
  const [automation, setAutomation] = useState<AutomationConfig>(DEFAULT_AUTOMATION);
  const [history, setHistory] = useState<AnalyzedRideRecord[]>(loadInitialHistory);

  // Single-phone simulator state
  const [selectedApp, setSelectedApp] = useState<Exclude<RideApp, 'Outro'>>('InDrive');
  const [activeOffer, setActiveOffer] = useState<RideOffer | null>(null);

  // Tablet 3-split simulator independent offers per pane
  const [splitOffers, setSplitOffers] = useState<Record<SplitZoneId, RideOffer | null>>({
    left: null,
    center: null,
    right: null,
  });

  const [pauseRemainingMs, setPauseRemainingMs] = useState(0);
  const [touchPauseRemainingMs, setTouchPauseRemainingMs] = useState(0);
  const [nextActionInMs, setNextActionInMs] = useState(
    DEFAULT_AUTOMATION.intervalSec * 1000
  );
  const [actionCount, setActionCount] = useState(0);
  const [lastGesture, setLastGesture] = useState<GestureEffect | null>(null);
  const [showSplash, setShowSplash] = useState(true);
  const [isAboutOpen, setIsAboutOpen] = useState(false);
  const [isLogoZoomOpen, setIsLogoZoomOpen] = useState(false);
  const [isDeviceSettingsOpen, setIsDeviceSettingsOpen] = useState(false);

  const cycleCounterRef = useRef(0);
  const gestureToggleRef = useRef<'tap' | 'swipe_down'>('tap');

  useEffect(() => {
    const timer = window.setTimeout(() => setShowSplash(false), 850);
    return () => window.clearTimeout(timer);
  }, []);

  // Espelha o comportamento do botão VOLTAR do Android no preview web:
  // fecha modais ou volta para a tela inicial ('simulator'); estando nela, não sai do app.
  const navStateRef = useRef({ activeTab, isAboutOpen, isLogoZoomOpen, isDeviceSettingsOpen });
  navStateRef.current = { activeTab, isAboutOpen, isLogoZoomOpen, isDeviceSettingsOpen };

  useEffect(() => {
    window.history.replaceState({ clickCertoRoot: true }, '', window.location.href);
    window.history.pushState({ clickCertoGuard: true }, '', window.location.href);

    const handlePopState = () => {
      const state = navStateRef.current;
      if (state.isLogoZoomOpen) {
        setIsLogoZoomOpen(false);
      } else if (state.isAboutOpen) {
        setIsAboutOpen(false);
      } else if (state.isDeviceSettingsOpen) {
        setIsDeviceSettingsOpen(false);
      } else if (state.activeTab !== 'simulator') {
        setActiveTab('simulator');
      }
      window.history.pushState({ clickCertoGuard: true }, '', window.location.href);
    };

    window.addEventListener('popstate', handlePopState);
    return () => window.removeEventListener('popstate', handlePopState);
  }, []);

  useEffect(() => {
    const root = document.documentElement;
    if (isDark) {
      root.classList.add('dark');
    } else {
      root.classList.remove('dark');
    }
    try {
      localStorage.setItem(STORAGE_THEME_KEY, isDark ? 'dark' : 'light');
    } catch {
      // ignore storage errors
    }
  }, [isDark]);

  useEffect(() => {
    try {
      localStorage.setItem(STORAGE_SETTINGS_KEY, JSON.stringify(settings));
    } catch {
      // ignore storage errors
    }
  }, [settings]);

  const handleAutoAcceptChange = useCallback((next: AutoAcceptConfig) => {
    setAutoAcceptConfig(next);
    try {
      localStorage.setItem(STORAGE_AUTO_ACCEPT_KEY, JSON.stringify(next));
    } catch {
      // ignore storage quota errors
    }
  }, []);

  useEffect(() => {
    try {
      localStorage.setItem(
        STORAGE_HISTORY_KEY,
        JSON.stringify(history.slice(0, 120))
      );
    } catch {
      // ignore storage errors
    }
  }, [history]);

  const activeCalc = useMemo(() => {
    if (!activeOffer) return null;
    return calculateRideMetrics(activeOffer, settings);
  }, [activeOffer, settings]);

  const splitCalcs = useMemo<Record<SplitZoneId, RideCalculation | null>>(() => {
    return {
      left: splitOffers.left ? calculateRideMetrics(splitOffers.left, settings) : null,
      center: splitOffers.center ? calculateRideMetrics(splitOffers.center, settings) : null,
      right: splitOffers.right ? calculateRideMetrics(splitOffers.right, settings) : null,
    };
  }, [splitOffers, settings]);

  const appendToHistory = useCallback(
    (
      offer: RideOffer,
      calc: RideCalculation,
      decision?: 'accepted' | 'rejected' | 'expired'
    ) => {
      setHistory((prev) => {
        const filtered = prev.filter((item) => item.offer.id !== offer.id);
        return [{ offer, calc, decision }, ...filtered].slice(0, 120);
      });
    },
    []
  );

  const handleClearFiltered = useCallback(
    (appFilter: 'Todas' | RideApp, decisionFilter: 'Todas' | 'accepted' | 'rejected') => {
      setHistory((prev) => {
        return prev.filter((item) => {
          const matchApp = appFilter === 'Todas' || item.offer.app === appFilter;
          const matchDecision =
            decisionFilter === 'Todas' || item.decision === decisionFilter;
          // Se o item casa com os filtros atuais, removemos (limpamos); caso contrário, mantemos.
          const matchesFilter = matchApp && matchDecision;
          return !matchesFilter;
        });
      });
    },
    []
  );

  const notifyRideOffer = useCallback((offer: RideOffer, calc: RideCalculation) => {
    if (typeof Notification !== 'undefined' && Notification.permission === 'granted') {
      try {
        new Notification(`${offer.app}: ${calc.verdictLabel} (${formatBRL(offer.fareBRL)})`, {
          body: `${formatBRL(calc.grossPerKm)}/km · ${formatBRL(calc.grossPerHour)}/h · ${offer.originAddress}`,
          icon: '/assets/aistudio/file_000000009734820e85bd048c38abc8b1_990225b7.png',
          badge: '/assets/aistudio/file_000000009734820e85bd048c38abc8b1_990225b7.png',
        });
      } catch {
        // ignore notification errors in restricted iframes
      }
    }
  }, []);

  const triggerRideOffer = useCallback(
    (preferredApp?: Exclude<RideApp, 'Outro'>) => {
      const offer = createSimulatedRide(preferredApp ?? selectedApp);
      const calc = calculateRideMetrics(offer, settings);
      setActiveOffer(offer);
      appendToHistory(offer, calc);
      notifyRideOffer(offer, calc);
      setPauseRemainingMs(automation.pauseOnRideSec * 1000);
    },
    [appendToHistory, automation.pauseOnRideSec, notifyRideOffer, selectedApp, settings]
  );

  const triggerSplitZoneRide = useCallback(
    (zoneId: SplitZoneId) => {
      const app = automation.splitZones[zoneId];
      const offer: RideOffer = {
        ...createSimulatedRide(app),
        zoneId,
      };
      const calc = calculateRideMetrics(offer, settings);
      setSplitOffers((prev) => ({ ...prev, [zoneId]: offer }));
      appendToHistory(offer, calc);
      notifyRideOffer(offer, calc);

      const shouldPause =
        automation.pauseTriggerScope === 'any_zone' ||
        zoneId === automation.activeClickerZone;
      if (shouldPause) {
        setPauseRemainingMs(automation.pauseOnRideSec * 1000);
      }
    },
    [
      appendToHistory,
      automation.activeClickerZone,
      automation.pauseOnRideSec,
      automation.pauseTriggerScope,
      automation.splitZones,
      notifyRideOffer,
      settings,
    ]
  );

  const triggerAllSplitRides = useCallback(() => {
    const leftOffer: RideOffer = {
      ...createSimulatedRide(automation.splitZones.left),
      zoneId: 'left',
    };
    const centerOffer: RideOffer = {
      ...createSimulatedRide(automation.splitZones.center),
      zoneId: 'center',
    };
    const rightOffer: RideOffer = {
      ...createSimulatedRide(automation.splitZones.right),
      zoneId: 'right',
    };
    setSplitOffers({
      left: leftOffer,
      center: centerOffer,
      right: rightOffer,
    });
    const leftCalc = calculateRideMetrics(leftOffer, settings);
    const centerCalc = calculateRideMetrics(centerOffer, settings);
    const rightCalc = calculateRideMetrics(rightOffer, settings);
    appendToHistory(leftOffer, leftCalc);
    appendToHistory(centerOffer, centerCalc);
    appendToHistory(rightOffer, rightCalc);
    notifyRideOffer(rightOffer, rightCalc);
    setPauseRemainingMs(automation.pauseOnRideSec * 1000);
  }, [appendToHistory, automation.pauseOnRideSec, automation.splitZones, notifyRideOffer, settings]);

  const dispatchGesture = useCallback(
    (type: 'tap' | 'swipe_down') => {
      setLastGesture({
        id: Date.now() + Math.random(),
        type,
        xPercent: automation.tapXPercent,
        yPercent: automation.tapYPercent,
      });
      setActionCount((c) => c + 1);
    },
    [automation.tapXPercent, automation.tapYPercent]
  );

  useEffect(() => {
    setNextActionInMs(automation.intervalSec * 1000);
  }, [automation.intervalSec]);

  useEffect(() => {
    setTouchPauseRemainingMs(0);
  }, [automation.enabled]);

  const handleSimulatorScreenTouch = useCallback(() => {
    if (!automation.enabled) return;
    const sec = Math.max(0, Math.min(120, automation.pauseOnTouchSec ?? 10));
    if (sec <= 0) return;
    setTouchPauseRemainingMs(sec * 1000);
  }, [automation.enabled, automation.pauseOnTouchSec]);

  // Core 100ms Automation & 10s Ride/Touch Pause Loop (Phone or Tablet 3-Split)
  useEffect(() => {
    const timer = window.setInterval(() => {
      if (touchPauseRemainingMs > 0) {
        setTouchPauseRemainingMs((prev) => Math.max(0, prev - 100));
      }

      if (pauseRemainingMs > 0) {
        setPauseRemainingMs((prev) => {
          const next = Math.max(0, prev - 100);
          if (next === 0) {
            if (deviceLayout === 'phone' && activeOffer && activeCalc) {
              appendToHistory(activeOffer, activeCalc, 'expired');
              setActiveOffer(null);
            } else if (deviceLayout === 'tablet_3') {
              (['left', 'center', 'right'] as SplitZoneId[]).forEach((zId) => {
                const zOffer = splitOffers[zId];
                const zCalc = splitCalcs[zId];
                if (zOffer && zCalc) {
                  appendToHistory(zOffer, zCalc, 'expired');
                }
              });
              setSplitOffers({ left: null, center: null, right: null });
            }
          }
          return next;
        });
        return;
      }

      if (touchPauseRemainingMs > 0) {
        return;
      }

      const clickerBlockedByOffer =
        deviceLayout === 'phone'
          ? Boolean(activeOffer)
          : automation.pauseTriggerScope === 'any_zone'
            ? Boolean(splitOffers.left || splitOffers.center || splitOffers.right)
            : Boolean(splitOffers[automation.activeClickerZone]);

      if (!automation.enabled || clickerBlockedByOffer) {
        return;
      }

      setNextActionInMs((prev) => {
        if (prev > 100) return prev - 100;

        let gestureType: 'tap' | 'swipe_down' = 'tap';
        if (automation.mode === 'swipe_down') {
          gestureType = 'swipe_down';
        } else if (automation.mode === 'alternate') {
          gestureType = gestureToggleRef.current;
          gestureToggleRef.current =
            gestureType === 'tap' ? 'swipe_down' : 'tap';
        }

        dispatchGesture(gestureType);
        cycleCounterRef.current += 1;

        if (automation.autoSimulateRides && cycleCounterRef.current % 3 === 0) {
          if (deviceLayout === 'phone') {
            triggerRideOffer(selectedApp);
          } else {
            // Alternate spawning a ride in the clicker zone or a random zone so user sees both behaviors
            const zones: SplitZoneId[] = ['left', 'center', 'right'];
            const targetZone =
              cycleCounterRef.current % 6 === 0
                ? zones[Math.floor(Math.random() * zones.length)]
                : automation.activeClickerZone;
            triggerSplitZoneRide(targetZone);
          }
        }

        return automation.intervalSec * 1000;
      });
    }, 100);

    return () => window.clearInterval(timer);
  }, [
    activeCalc,
    activeOffer,
    appendToHistory,
    automation.activeClickerZone,
    automation.autoSimulateRides,
    automation.enabled,
    automation.intervalSec,
    automation.mode,
    automation.pauseTriggerScope,
    deviceLayout,
    dispatchGesture,
    pauseRemainingMs,
    touchPauseRemainingMs,
    selectedApp,
    splitCalcs,
    splitOffers,
    triggerRideOffer,
    triggerSplitZoneRide,
  ]);

  const handleAcceptRide = () => {
    if (!activeOffer || !activeCalc) return;
    appendToHistory(activeOffer, activeCalc, 'accepted');
    setActiveOffer(null);
    setPauseRemainingMs(0);
    setNextActionInMs(automation.intervalSec * 1000);
  };

  const handleRejectRide = () => {
    if (!activeOffer || !activeCalc) return;
    appendToHistory(activeOffer, activeCalc, 'rejected');
    setActiveOffer(null);
    setPauseRemainingMs(0);
    setNextActionInMs(automation.intervalSec * 1000);
  };

  const handleAcceptSplitRide = (zoneId: SplitZoneId) => {
    const offer = splitOffers[zoneId];
    const calc = splitCalcs[zoneId];
    if (!offer || !calc) return;
    appendToHistory(offer, calc, 'accepted');
    setSplitOffers((prev) => {
      const next = { ...prev, [zoneId]: null };
      const stillAny = next.left || next.center || next.right;
      if (!stillAny || zoneId === automation.activeClickerZone) {
        setPauseRemainingMs(0);
      }
      return next;
    });
  };

  const handleRejectSplitRide = (zoneId: SplitZoneId) => {
    const offer = splitOffers[zoneId];
    const calc = splitCalcs[zoneId];
    if (!offer || !calc) return;
    appendToHistory(offer, calc, 'rejected');
    setSplitOffers((prev) => {
      const next = { ...prev, [zoneId]: null };
      const stillAny = next.left || next.center || next.right;
      if (!stillAny || zoneId === automation.activeClickerZone) {
        setPauseRemainingMs(0);
      }
      return next;
    });
  };

  const handleAiRideDetected = useCallback(
    (offer: RideOffer, calc: RideCalculation) => {
      appendToHistory(offer, calc);
      if (automation.enabled) {
        setPauseRemainingMs(automation.pauseOnRideSec * 1000);
      }
    },
    [appendToHistory, automation.enabled, automation.pauseOnRideSec]
  );

  const handleSeedSampleHistory = useCallback(() => {
    const now = new Date();
    const samples: Array<{
      app: Exclude<RideApp, 'Outro'>;
      hour: number;
      origin: string;
      dest: string;
      fare: number;
      pKm: number;
      pMin: number;
      tKm: number;
      tMin: number;
      rating: string;
    }> = [
      { app: 'Uber', hour: 7, origin: 'Av. Paulista, 1374 · Bela Vista', dest: 'Rua Funchal, 418 · Vila Olímpia', fare: 26.8, pKm: 0.8, pMin: 3, tKm: 6.4, tMin: 16, rating: '4.94' },
      { app: '99', hour: 8, origin: 'Av. Paulista, 900 · Bela Vista', dest: 'Rua Augusta, 1900 · Jardins', fare: 17.5, pKm: 0.6, pMin: 2, tKm: 3.4, tMin: 11, rating: '4.89' },
      { app: 'InDrive', hour: 8, origin: 'Av. Brigadeiro Luís Antônio · Bela Vista', dest: 'Shopping Eldorado · Pinheiros', fare: 24.0, pKm: 1.0, pMin: 4, tKm: 5.8, tMin: 15, rating: '4.91' },
      { app: 'Uber', hour: 13, origin: 'Shopping Eldorado · Pinheiros', dest: 'Av. Faria Lima, 3477 · Itaim Bibi', fare: 21.9, pKm: 0.7, pMin: 3, tKm: 4.9, tMin: 13, rating: '4.96' },
      { app: 'InDrive', hour: 17, origin: 'Av. Rebouças, 2400 · Pinheiros', dest: 'Av. Paulista, 1800 · Bela Vista', fare: 25.0, pKm: 0.9, pMin: 4, tKm: 5.2, tMin: 16, rating: '4.88' },
      { app: '99', hour: 18, origin: 'Rua Funchal, 200 · Vila Olímpia', dest: 'Aeroporto de Congonhas · Congonhas', fare: 34.5, pKm: 1.1, pMin: 4, tKm: 8.6, tMin: 20, rating: '4.95' },
      { app: 'Uber', hour: 18, origin: 'Rua Gomes de Carvalho · Vila Olímpia', dest: 'Parque Ibirapuera · Moema', fare: 22.4, pKm: 0.8, pMin: 3, tKm: 4.7, tMin: 13, rating: '4.92' },
      { app: 'InDrive', hour: 19, origin: 'Aeroporto de Congonhas · Congonhas', dest: 'Alameda Santos, 960 · Jardins', fare: 36.0, pKm: 0.5, pMin: 2, tKm: 9.2, tMin: 21, rating: '4.97' },
      { app: 'Uber', hour: 22, origin: 'Rua Augusta, 2100 · Jardins', dest: 'Estação Vila Mariana · Vila Mariana', fare: 24.5, pKm: 0.9, pMin: 3, tKm: 6.1, tMin: 14, rating: '4.90' },
      { app: '99', hour: 23, origin: 'Rua Joaquim Floriano · Itaim Bibi', dest: 'Rua Vergueiro, 3100 · Vila Mariana', fare: 27.2, pKm: 1.0, pMin: 3, tKm: 7.2, tMin: 16, rating: '4.86' },
    ];

    const generated: AnalyzedRideRecord[] = samples.map((s, idx) => {
      const ts = new Date(now);
      ts.setHours(s.hour, (idx * 11) % 55, 0, 0);
      const offer: RideOffer = {
        id: `sample_${Date.now()}_${idx}`,
        app: s.app,
        category:
          s.app === 'Uber'
            ? (['Uber X', 'Comfort', 'Black', 'Green'][idx % 4] ?? 'Uber X')
            : s.app === '99'
              ? (['Pop', 'Pop Express', 'Plus', '99 Eletric Pro'][idx % 4] ?? 'Pop')
              : 'InDrive Carro',
        fareBRL: s.fare,
        pickupDistanceKm: s.pKm,
        pickupTimeMin: s.pMin,
        tripDistanceKm: s.tKm,
        tripTimeMin: s.tMin,
        originAddress: s.origin,
        destinationAddress: s.dest,
        originRegion: s.origin.split('·')[1]?.trim() || 'Centro',
        destinationRegion: s.dest.split('·')[1]?.trim() || 'Centro',
        passengerRating: s.rating,
        dynamicBoost: idx % 3 === 0 ? '+R$ 3,50' : '',
        source: 'simulator',
        timestamp: ts.getTime(),
      };
      return {
        offer,
        calc: calculateRideMetrics(offer, settings),
        decision: 'accepted',
      };
    });

    setHistory((prev) => [...generated, ...prev].slice(0, 120));
  }, [settings]);

  const kpis = useMemo(() => {
    if (history.length === 0) {
      return { total: 0, greenRate: 0, avgPerHour: 0, avgPerKm: 0 };
    }
    const greenCount = history.filter((r) => r.calc.verdict === 'green').length;
    const sumHour = history.reduce((acc, r) => acc + r.calc.grossPerHour, 0);
    const sumKm = history.reduce((acc, r) => acc + r.calc.grossPerKm, 0);
    return {
      total: history.length,
      greenRate: Math.round((greenCount / history.length) * 100),
      avgPerHour: sumHour / history.length,
      avgPerKm: sumKm / history.length,
    };
  }, [history]);

  const navItems: Array<{ id: WorkspaceTab; label: string }> = [
    { id: 'simulator', label: 'Simulador' },
    { id: 'ocr', label: 'Leitor IA' },
    { id: 'heatmap', label: 'Mapa de Calor' },
    { id: 'history', label: 'Histórico' },
    { id: 'android', label: 'Módulo Android' },
  ];

  return (
    <div className="min-h-screen flex flex-col bg-slate-50 text-slate-900 dark:bg-[#0B0F17] dark:text-slate-100 pb-20 md:pb-8">
      {showSplash && (
        <div
          className="fixed inset-0 z-[70] flex flex-col items-center justify-center bg-white p-6 cursor-pointer"
          onClick={() => setShowSplash(false)}
          role="presentation"
        >
          <img
            src="/assets/aistudio/file_000000009734820e85bd048c38abc8b1_990225b7.png"
            alt="CLICK CERTO — GKD Mobility"
            className="w-60 h-60 sm:w-72 sm:h-72 object-contain"
          />
          <p className="mt-4 text-xs font-medium text-slate-500 tracking-wide">
            Toque para entrar
          </p>
        </div>
      )}

      {/* Top Bar Contract: 3 zones separated by gap-8 */}
      <header className="sticky top-0 z-40 h-14 bg-white/90 dark:bg-[#0B0F17]/90 backdrop-blur-md border-b border-slate-200 dark:border-slate-800 px-4 sm:px-6">
        <div className="max-w-7xl mx-auto h-full flex items-center justify-between gap-4 sm:gap-8">
          <div className="flex items-center gap-2.5 shrink-0">
            <button
              type="button"
              onClick={() => setIsLogoZoomOpen(true)}
              className="w-10 h-10 p-0.5 rounded-xl overflow-hidden border border-slate-200 dark:border-slate-700 bg-white shrink-0 hover:scale-105 transition-transform focus:outline-none focus:ring-2 focus:ring-emerald-500 shadow-xs"
              title="Ampliar logotipo CLICK CERTO"
              aria-label="Abrir logotipo CLICK CERTO em tamanho grande"
            >
              <img
                src="/assets/aistudio/file_000000009734820e85bd048c38abc8b1_990225b7.png"
                alt="Logotipo CLICK CERTO — GKD Mobility"
                className="w-full h-full object-contain"
              />
            </button>
            <button
              type="button"
              onClick={() => setIsAboutOpen(true)}
              className="text-left group focus:outline-none"
              title="Clique para saber para que serve o CLICK CERTO"
            >
              <span className="block text-base sm:text-lg font-bold tracking-tight text-slate-900 dark:text-white group-hover:text-emerald-600 dark:group-hover:text-emerald-400 transition-colors whitespace-nowrap leading-tight">
                CLICK CERTO
              </span>
              <span className="block text-[10px] font-medium text-slate-500 dark:text-slate-400 leading-none">
                GKD Mobility
              </span>
            </button>
          </div>

          <nav
            className="hidden md:flex items-center gap-6 text-sm font-medium"
            aria-label="Navegação principal"
          >
            {navItems.map((item) => (
              <button
                key={item.id}
                type="button"
                onClick={() => setActiveTab(item.id)}
                className={`py-1 transition-colors whitespace-nowrap shrink-0 border-b-2 ${
                  activeTab === item.id
                    ? 'border-emerald-500 text-slate-900 dark:text-white'
                    : 'border-transparent text-slate-600 dark:text-slate-400 hover:text-slate-900 dark:hover:text-white'
                }`}
              >
                {item.label}
              </button>
            ))}
          </nav>

          <div className="flex items-center gap-2 shrink-0">
            <button
              type="button"
              onClick={() => setIsDeviceSettingsOpen(true)}
              className="inline-flex items-center justify-center w-[38px] h-[38px] rounded-xl border border-slate-200 dark:border-slate-700 bg-white dark:bg-slate-900 hover:bg-slate-100 dark:hover:bg-slate-800 text-slate-700 dark:text-slate-200 transition-colors"
              title="Configurações do aparelho (Notificações, permissões e manual)"
              aria-label="Configurações do aparelho"
            >
              <Settings className="w-4 h-4" />
            </button>
            <button
              type="button"
              onClick={() => {
                setActiveTab('simulator');
                setAutomation((prev) => ({ ...prev, enabled: !prev.enabled }));
              }}
              className={`px-4 py-2 rounded-xl text-xs font-semibold transition-colors whitespace-nowrap shrink-0 min-h-[38px] ${
                automation.enabled
                  ? 'bg-rose-600 hover:bg-rose-500 text-white'
                  : 'bg-emerald-600 hover:bg-emerald-500 text-white'
              }`}
            >
              {automation.enabled ? 'Pausar Automação' : 'Iniciar Automação'}
            </button>
          </div>
        </div>
      </header>

      <main className="flex-1 w-full max-w-7xl mx-auto px-4 sm:px-6 pt-6 space-y-6">
        {/* Workspace Toolbar: Title + Device Layout Switcher + Day/Night Switch */}
        <div className="flex flex-wrap items-center justify-between gap-4">
          <div>
            <h1 className="text-2xl sm:text-3xl font-bold tracking-tight text-slate-900 dark:text-white">
              Calculadora de Ganhos e Automação Multi-Tela
            </h1>
            <p className="text-sm text-slate-600 dark:text-slate-400 mt-1">
              Leitura independente em tela dividida em 3 partes (99, Uber e InDrive) com clicador isolado em apenas uma tela e pausa de 10s.
            </p>
          </div>

          <div className="flex flex-wrap items-center gap-2.5">
            {activeTab === 'simulator' && (
              <div
                className="inline-flex p-1 rounded-xl border border-slate-200 dark:border-slate-800 bg-white dark:bg-slate-900"
                role="tablist"
                aria-label="Modo de dispositivo"
              >
                <button
                  type="button"
                  role="tab"
                  aria-selected={deviceLayout === 'tablet_3'}
                  onClick={() => {
                    setDeviceLayout('tablet_3');
                    setPauseRemainingMs(0);
                  }}
                  className={`px-3 py-1.5 rounded-lg text-xs font-semibold inline-flex items-center gap-1.5 transition-colors whitespace-nowrap ${
                    deviceLayout === 'tablet_3'
                      ? 'bg-emerald-600 text-white'
                      : 'text-slate-600 dark:text-slate-400 hover:text-slate-900 dark:hover:text-white'
                  }`}
                >
                  <Tablet className="w-3.5 h-3.5" />
                  Tablet 3 Telas
                </button>
                <button
                  type="button"
                  role="tab"
                  aria-selected={deviceLayout === 'phone'}
                  onClick={() => {
                    setDeviceLayout('phone');
                    setPauseRemainingMs(0);
                  }}
                  className={`px-3 py-1.5 rounded-lg text-xs font-semibold inline-flex items-center gap-1.5 transition-colors whitespace-nowrap ${
                    deviceLayout === 'phone'
                      ? 'bg-emerald-600 text-white'
                      : 'text-slate-600 dark:text-slate-400 hover:text-slate-900 dark:hover:text-white'
                  }`}
                >
                  <Smartphone className="w-3.5 h-3.5" />
                  Celular 1 Tela
                </button>
              </div>
            )}

            <button
              type="button"
              onClick={() => setIsDark((d) => !d)}
              className="inline-flex items-center gap-2 px-3.5 py-2 rounded-xl border border-slate-200 dark:border-slate-800 bg-white dark:bg-slate-900 text-xs font-medium text-slate-700 dark:text-slate-200 hover:bg-slate-100 dark:hover:bg-slate-800 transition-colors min-h-[40px] whitespace-nowrap shrink-0"
            >
              {isDark ? (
                <>
                  <Sun className="w-4 h-4 text-amber-400" />
                  Modo Dia
                </>
              ) : (
                <>
                  <Moon className="w-4 h-4 text-slate-600" />
                  Modo Noite
                </>
              )}
            </button>
          </div>
        </div>

        {activeTab === 'simulator' && (
          <div className="space-y-6">
            {deviceLayout === 'tablet_3' ? (
              <div className="space-y-6">
                <div
                  onPointerDownCapture={handleSimulatorScreenTouch}
                  className="rounded-2xl border border-slate-200 dark:border-slate-800 bg-white dark:bg-slate-900 p-5"
                >
                  <TabletSplitSimulator
                    splitOffers={splitOffers}
                    splitCalcs={splitCalcs}
                    automation={automation}
                    onChangeZoneApp={(zoneId, app) =>
                      setAutomation((prev) => ({
                        ...prev,
                        splitZones: { ...prev.splitZones, [zoneId]: app },
                      }))
                    }
                    onSelectClickerZone={(zoneId) =>
                      setAutomation((prev) => ({
                        ...prev,
                        activeClickerZone: zoneId,
                      }))
                    }
                    onUpdateTapPoint={(xPercent, yPercent) =>
                      setAutomation((prev) => ({
                        ...prev,
                        tapXPercent: xPercent,
                        tapYPercent: yPercent,
                      }))
                    }
                    onToggleAutomation={() =>
                      setAutomation((prev) => ({ ...prev, enabled: !prev.enabled }))
                    }
                    pauseRemainingMs={Math.max(pauseRemainingMs, touchPauseRemainingMs)}
                    nextActionInMs={nextActionInMs}
                    actionCount={actionCount}
                    lastGesture={lastGesture}
                    onTriggerZoneRide={triggerSplitZoneRide}
                    onTriggerAllRides={triggerAllSplitRides}
                    onAcceptZoneRide={handleAcceptSplitRide}
                    onRejectZoneRide={handleRejectSplitRide}
                  />
                </div>

                <AutomationSettingsPanel
                  deviceLayout={deviceLayout}
                  settings={settings}
                  onChangeSettings={setSettings}
                  automation={automation}
                  onChangeAutomation={setAutomation}
                  onManualAction={dispatchGesture}
                  autoAcceptConfig={autoAcceptConfig}
                  onChangeAutoAccept={handleAutoAcceptChange}
                  onOpenSpRegionsMap={() => setActiveTab('heatmap')}
                />
              </div>
            ) : (
              <div className="grid grid-cols-1 lg:grid-cols-12 gap-6 items-stretch">
                <div
                  onPointerDownCapture={handleSimulatorScreenTouch}
                  className="lg:col-span-5 rounded-2xl border border-slate-200 dark:border-slate-800 bg-white dark:bg-slate-900 p-5"
                >
                  <DriverPhoneSimulator
                    selectedApp={selectedApp}
                    onSelectApp={setSelectedApp}
                    activeOffer={activeOffer}
                    activeCalc={activeCalc}
                    automation={automation}
                    onUpdateTapPoint={(xPercent, yPercent) =>
                      setAutomation((prev) => ({
                        ...prev,
                        tapXPercent: xPercent,
                        tapYPercent: yPercent,
                      }))
                    }
                    onToggleAutomation={() =>
                      setAutomation((prev) => ({ ...prev, enabled: !prev.enabled }))
                    }
                    pauseRemainingMs={Math.max(pauseRemainingMs, touchPauseRemainingMs)}
                    nextActionInMs={nextActionInMs}
                    actionCount={actionCount}
                    lastGesture={lastGesture}
                    onTriggerRide={triggerRideOffer}
                    onAcceptRide={handleAcceptRide}
                    onRejectRide={handleRejectRide}
                  />
                </div>

                <div className="lg:col-span-7">
                  <AutomationSettingsPanel
                    deviceLayout={deviceLayout}
                    settings={settings}
                    onChangeSettings={setSettings}
                    automation={automation}
                    onChangeAutomation={setAutomation}
                    onManualAction={dispatchGesture}
                    autoAcceptConfig={autoAcceptConfig}
                    onChangeAutoAccept={handleAutoAcceptChange}
                    onOpenSpRegionsMap={() => setActiveTab('heatmap')}
                  />
                </div>
              </div>
            )}

            {/* Full-Width 4-Column KPI Strip */}
            <section
              aria-label="Resumo da sessão"
              className="grid grid-cols-2 lg:grid-cols-4 gap-4"
            >
              <div className="rounded-2xl border border-slate-200 dark:border-slate-800 bg-white dark:bg-slate-900 p-4">
                <p className="text-xs text-slate-500 dark:text-slate-400">
                  Corridas Analisadas
                </p>
                <p className="text-2xl font-bold font-mono tabular-nums text-slate-900 dark:text-white mt-1">
                  {kpis.total}
                </p>
              </div>

              <div className="rounded-2xl border border-slate-200 dark:border-slate-800 bg-white dark:bg-slate-900 p-4">
                <p className="text-xs text-slate-500 dark:text-slate-400">
                  Taxa Semáforo Verde
                </p>
                <p className="text-2xl font-bold font-mono tabular-nums text-emerald-600 dark:text-emerald-400 mt-1">
                  {kpis.greenRate}%
                </p>
              </div>

              <div className="rounded-2xl border border-slate-200 dark:border-slate-800 bg-white dark:bg-slate-900 p-4">
                <p className="text-xs text-slate-500 dark:text-slate-400">
                  Média por Hora
                </p>
                <p className="text-2xl font-bold font-mono tabular-nums text-slate-900 dark:text-white mt-1">
                  {formatBRL(kpis.avgPerHour)}
                  <span className="text-xs font-normal text-slate-400">/h</span>
                </p>
              </div>

              <div className="rounded-2xl border border-slate-200 dark:border-slate-800 bg-white dark:bg-slate-900 p-4">
                <p className="text-xs text-slate-500 dark:text-slate-400">
                  Média por km
                </p>
                <p className="text-2xl font-bold font-mono tabular-nums text-slate-900 dark:text-white mt-1">
                  {formatBRL(kpis.avgPerKm)}
                  <span className="text-xs font-normal text-slate-400">/km</span>
                </p>
              </div>
            </section>
          </div>
        )}

        {activeTab === 'ocr' && (
          <ScreenReaderPanel
            settings={settings}
            pauseOnRideSec={automation.pauseOnRideSec}
            splitZones={automation.splitZones}
            onRideDetected={handleAiRideDetected}
          />
        )}

        {activeTab === 'history' && (
          <RideHistoryPanel
            records={history}
            onDeleteRecord={(id) =>
              setHistory((prev) => prev.filter((item) => item.offer.id !== id))
            }
            onClearFiltered={handleClearFiltered}
          />
        )}

        {activeTab === 'heatmap' && (
          <HeatmapPanel
            records={history}
            onSeedSampleHistory={handleSeedSampleHistory}
            autoAcceptConfig={autoAcceptConfig}
            onAutoAcceptChange={handleAutoAcceptChange}
          />
        )}

        {activeTab === 'android' && <AndroidBlueprintPanel />}
      </main>

      <nav
        className="md:hidden fixed bottom-0 left-0 right-0 z-40 h-14 bg-white/95 dark:bg-[#0B0F17]/95 backdrop-blur-md border-t border-slate-200 dark:border-slate-800 grid grid-cols-5 items-center"
        aria-label="Navegação móvel"
      >
        <button
          type="button"
          onClick={() => setActiveTab('simulator')}
          className={`flex flex-col items-center justify-center h-full text-[10px] font-medium ${
            activeTab === 'simulator'
              ? 'text-emerald-600 dark:text-emerald-400'
              : 'text-slate-500 dark:text-slate-400'
          }`}
        >
          <Activity className="w-4 h-4 mb-0.5" />
          <span>Simulador</span>
        </button>
        <button
          type="button"
          onClick={() => setActiveTab('ocr')}
          className={`flex flex-col items-center justify-center h-full text-[10px] font-medium ${
            activeTab === 'ocr'
              ? 'text-emerald-600 dark:text-emerald-400'
              : 'text-slate-500 dark:text-slate-400'
          }`}
        >
          <ScanText className="w-4 h-4 mb-0.5" />
          <span>Leitor IA</span>
        </button>
        <button
          type="button"
          onClick={() => setActiveTab('heatmap')}
          className={`flex flex-col items-center justify-center h-full text-[10px] font-medium ${
            activeTab === 'heatmap'
              ? 'text-emerald-600 dark:text-emerald-400'
              : 'text-slate-500 dark:text-slate-400'
          }`}
        >
          <Flame className="w-4 h-4 mb-0.5" />
          <span>Calor</span>
        </button>
        <button
          type="button"
          onClick={() => setActiveTab('history')}
          className={`flex flex-col items-center justify-center h-full text-[10px] font-medium ${
            activeTab === 'history'
              ? 'text-emerald-600 dark:text-emerald-400'
              : 'text-slate-500 dark:text-slate-400'
          }`}
        >
          <History className="w-4 h-4 mb-0.5" />
          <span>Histórico</span>
        </button>
        <button
          type="button"
          onClick={() => setActiveTab('android')}
          className={`flex flex-col items-center justify-center h-full text-[10px] font-medium ${
            activeTab === 'android'
              ? 'text-emerald-600 dark:text-emerald-400'
              : 'text-slate-500 dark:text-slate-400'
          }`}
        >
          <Smartphone className="w-4 h-4 mb-0.5" />
          <span>Android</span>
        </button>
      </nav>

      <DeviceSettingsModal
        isOpen={isDeviceSettingsOpen}
        onClose={() => setIsDeviceSettingsOpen(false)}
        onOpenAbout={() => setIsAboutOpen(true)}
        onOpenLogoZoom={() => setIsLogoZoomOpen(true)}
      />

      <AboutGiroCertoModal
        isAboutOpen={isAboutOpen}
        isLogoZoomOpen={isLogoZoomOpen}
        onCloseAbout={() => setIsAboutOpen(false)}
        onOpenLogoZoom={() => setIsLogoZoomOpen(true)}
        onCloseLogoZoom={() => setIsLogoZoomOpen(false)}
      />
    </div>
  );
}
