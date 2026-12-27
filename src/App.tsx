import {
  Activity,
  CalendarDays,
  Cloud,
  Columns2,
  Flame,
  History,
  Moon,
  ScanText,
  Settings,
  Smartphone,
  Sun,
  Tablet,
  X,
} from 'lucide-react';
import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { AboutGiroCertoModal } from './components/AboutGiroCertoModal';
import { AndroidBlueprintPanel } from './components/AndroidBlueprintPanel';
import { AutomationSettingsPanel } from './components/AutomationSettingsPanel';
import { CloudAccountModal } from './components/CloudAccountModal';
import { DeviceSettingsModal } from './components/DeviceSettingsModal';
import {
  DriverPhoneSimulator,
  type GestureEffect,
} from './components/DriverPhoneSimulator';
import { HeatmapPanel } from './components/HeatmapPanel';
import {
  type HistoryPeriodFilter,
  matchesHistoryPeriod,
  RideHistoryPanel,
} from './components/RideHistoryPanel';
import { evaluateRideRiskArea } from './components/RiskAreaMapPanel';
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
  RiskAreaConfig,
  Split2Orientation,
  SplitZoneId,
} from './types/ride';
import { DEFAULT_AUTO_ACCEPT_CONFIG, DEFAULT_RISK_AREA_CONFIG } from './types/ride';
import {
  buildDayComparisonSummaries,
  computeWeightedStats,
  dedupeRideRecords,
  filterRecordsByPeriod,
  isNearDuplicateOffer,
  mergeRideRecord,
  todayDayKey,
  yesterdayDayKey,
  type KpiPeriod,
} from './utils/rideAnalytics';
import {
  calculateRideMetrics,
  createSimulatedRide,
  DEFAULT_DRIVER_SETTINGS,
  formatBRL,
} from './utils/rideCalculator';
import {
  buildRideIdentityKey,
  RISK_AREA_SPEECH_MESSAGE,
  shouldAlertSameRide,
  speakRiskAreaAlert,
  speakSoftRideVerdict,
} from './utils/rideVoice';
import { sanitizePreferredHexKeys } from './utils/spHexGrid';

type WorkspaceTab = 'simulator' | 'ocr' | 'history' | 'heatmap' | 'android';

const STORAGE_SETTINGS_KEY = 'rotalucro_settings_v1';
const STORAGE_HISTORY_KEY = 'rotalucro_history_v1';
const STORAGE_THEME_KEY = 'rotalucro_theme_v1';
const STORAGE_AUTO_ACCEPT_KEY = 'rotalucro_auto_accept_v1';
const STORAGE_RISK_AREA_KEY = 'rotalucro_risk_area_v1';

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
    return Array.isArray(parsed) ? dedupeRideRecords(parsed) : [];
  } catch {
    return [];
  }
}

function detectDeviceLayout(): DeviceLayoutMode {
  if (typeof window === 'undefined') return 'tablet_3';
  const w = window.innerWidth;
  if (w < 640) return 'phone';
  if (w < 1024) return 'split_2';
  return 'tablet_3';
}

export default function App() {
  const [activeTab, setActiveTab] = useState<WorkspaceTab>('simulator');
  const [autoLayout, setAutoLayout] = useState<boolean>(true);
  const [deviceLayout, setDeviceLayout] = useState<DeviceLayoutMode>(detectDeviceLayout);
  const [split2Orientation, setSplit2Orientation] = useState<Split2Orientation>(() =>
    typeof window !== 'undefined' && window.innerWidth < window.innerHeight
      ? 'vertical'
      : 'horizontal'
  );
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
  const [riskAreaConfig, setRiskAreaConfig] = useState<RiskAreaConfig>(() => {
    try {
      const raw = localStorage.getItem(STORAGE_RISK_AREA_KEY);
      if (!raw) return DEFAULT_RISK_AREA_CONFIG;
      const parsed = JSON.parse(raw);
      return {
        ...DEFAULT_RISK_AREA_CONFIG,
        ...parsed,
        enabled: parsed?.enabled !== false,
        alertMode:
          parsed?.alertMode === 'origin' || parsed?.alertMode === 'dest' ? parsed.alertMode : 'either',
        riskHexKeys: Array.isArray(parsed?.riskHexKeys)
          ? sanitizePreferredHexKeys(parsed.riskHexKeys)
          : [],
      };
    } catch {
      return DEFAULT_RISK_AREA_CONFIG;
    }
  });
  const [riskAlertBanner, setRiskAlertBanner] = useState<string | null>(null);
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
  const [isCloudModalOpen, setIsCloudModalOpen] = useState(false);
  const [kpiPeriod, setKpiPeriod] = useState<KpiPeriod>('today');
  const [isAllDaysDialogOpen, setIsAllDaysDialogOpen] = useState(false);

  const cycleCounterRef = useRef(0);
  const gestureToggleRef = useRef<'tap' | 'swipe_down'>('tap');
  const recentPopupAlertMapRef = useRef<Map<string, number>>(new Map());

  useEffect(() => {
    const timer = window.setTimeout(() => setShowSplash(false), 850);
    return () => window.clearTimeout(timer);
  }, []);

  // Espelha o comportamento do botão VOLTAR do Android no preview web:
  // fecha modais ou volta para a tela inicial ('simulator'); estando nela, não sai do app.
  const navStateRef = useRef({
    activeTab,
    isAboutOpen,
    isLogoZoomOpen,
    isDeviceSettingsOpen,
    isAllDaysDialogOpen,
  });
  navStateRef.current = {
    activeTab,
    isAboutOpen,
    isLogoZoomOpen,
    isDeviceSettingsOpen,
    isAllDaysDialogOpen,
  };

  useEffect(() => {
    window.history.replaceState({ clickCertoRoot: true }, '', window.location.href);
    window.history.pushState({ clickCertoGuard: true }, '', window.location.href);

    const handlePopState = () => {
      const state = navStateRef.current;
      if (state.isAllDaysDialogOpen) {
        setIsAllDaysDialogOpen(false);
      } else if (state.isLogoZoomOpen) {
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

  // Ajusta automaticamente entre celular e tablet conforme tamanho/rotação da tela
  useEffect(() => {
    const handleResize = () => {
      if (autoLayout) {
        setDeviceLayout(detectDeviceLayout());
      }
      setSplit2Orientation(window.innerWidth < window.innerHeight ? 'vertical' : 'horizontal');
    };
    window.addEventListener('resize', handleResize);
    return () => window.removeEventListener('resize', handleResize);
  }, [autoLayout]);

  // Garante que o clicador não fique apontado para a zona 'center' ao mudar para divisão em 2
  useEffect(() => {
    if (deviceLayout === 'split_2' && automation.activeClickerZone === 'center') {
      setAutomation((prev) => ({ ...prev, activeClickerZone: 'left' }));
    }
  }, [deviceLayout, automation.activeClickerZone]);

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

  const handleRiskAreaChange = useCallback((next: RiskAreaConfig) => {
    setRiskAreaConfig(next);
    try {
      localStorage.setItem(STORAGE_RISK_AREA_KEY, JSON.stringify(next));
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
      decision?: 'accepted' | 'rejected' | 'expired',
      options?: { autoAccepted?: boolean; autoAcceptReason?: string }
    ) => {
      const incoming: AnalyzedRideRecord = {
        offer,
        calc,
        decision,
        ...(decision === 'accepted' && options?.autoAccepted
          ? {
              autoAccepted: true,
              ...(options.autoAcceptReason
                ? { autoAcceptReason: options.autoAcceptReason }
                : {}),
            }
          : {}),
      };
      setHistory((prev) => {
        const matchIdx = prev.findIndex((item) => isNearDuplicateOffer(item.offer, offer));
        if (matchIdx >= 0) {
          const merged = mergeRideRecord(prev[matchIdx], incoming);
          const rest = prev.filter((_, idx) => idx !== matchIdx);
          return [merged, ...rest].slice(0, 120);
        }
        return [incoming, ...prev].slice(0, 120);
      });
    },
    []
  );

  const handleClearFiltered = useCallback(
    (
      appFilter: 'Todas' | RideApp,
      decisionFilter: 'Todas' | 'accepted' | 'rejected',
      periodFilter: HistoryPeriodFilter = 'ALL',
      customDayKey?: string
    ) => {
      const nowMs = Date.now();
      setHistory((prev) => {
        return prev.filter((item) => {
          const matchApp = appFilter === 'Todas' || item.offer.app === appFilter;
          const matchDecision =
            decisionFilter === 'Todas' || item.decision === decisionFilter;
          const matchPeriod = matchesHistoryPeriod(
            item.offer.timestamp,
            periodFilter,
            customDayKey,
            nowMs
          );
          // Se o item casa com os filtros atuais, removemos (limpamos); caso contrário, mantemos.
          const matchesFilter = matchApp && matchDecision && matchPeriod;
          return !matchesFilter;
        });
      });
    },
    []
  );

  const notifyRideOffer = useCallback(
    (offer: RideOffer, calc: RideCalculation) => {
      const rideKey = buildRideIdentityKey(offer);
      if (!shouldAlertSameRide(rideKey, recentPopupAlertMapRef.current)) {
        return;
      }

      speakSoftRideVerdict(offer, calc, {
        enabled: settings.voiceReadEnabled ?? true,
        voiceGender: settings.voiceGender ?? 'female',
      });

      const riskMatch = evaluateRideRiskArea(offer, riskAreaConfig);
      if (riskMatch.matched) {
        setRiskAlertBanner(`${RISK_AREA_SPEECH_MESSAGE} (${riskMatch.whereLabel})`);
        window.setTimeout(() => setRiskAlertBanner(null), 7000);
        speakRiskAreaAlert({
          enabled: settings.voiceReadEnabled ?? true,
          rideKey,
          voiceGender: settings.voiceGender ?? 'female',
        });
      }

      if (typeof Notification !== 'undefined' && Notification.permission === 'granted') {
        try {
          new Notification(
            riskMatch.matched
              ? `⚠ Área de Risco · ${offer.app} (${formatBRL(offer.fareBRL)})`
              : `${offer.app}: ${calc.verdictLabel} (${formatBRL(offer.fareBRL)})`,
            {
              body: riskMatch.matched
                ? `${RISK_AREA_SPEECH_MESSAGE} (${riskMatch.whereLabel})`
                : `${formatBRL(calc.grossPerKm)}/km · ${formatBRL(calc.grossPerHour)}/h · ${offer.originAddress}`,
              icon: '/assets/aistudio/file_000000009734820e85bd048c38abc8b1_990225b7.png',
              badge: '/assets/aistudio/file_000000009734820e85bd048c38abc8b1_990225b7.png',
            }
          );
        } catch {
          // ignore notification errors in restricted iframes
        }
      }
    },
    [riskAreaConfig, settings.voiceGender, settings.voiceReadEnabled]
  );

  const triggerRideOffer = useCallback(
    (preferredApp?: Exclude<RideApp, 'Outro'>) => {
      const offer = createSimulatedRide(preferredApp ?? selectedApp);
      const calc = calculateRideMetrics(offer, settings);
      setActiveOffer(offer);
      appendToHistory(offer, calc);
      notifyRideOffer(offer, calc);
      const pauseSec = offer.app === '99' ? Math.max(10, automation.pauseOnRideSec) : automation.pauseOnRideSec;
      setPauseRemainingMs(pauseSec * 1000);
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
        const pauseSec = offer.app === '99' ? Math.max(10, automation.pauseOnRideSec) : automation.pauseOnRideSec;
        setPauseRemainingMs(pauseSec * 1000);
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
    const zones: SplitZoneId[] =
      deviceLayout === 'split_2' ? ['left', 'right'] : ['left', 'center', 'right'];
    const nextOffers: Record<SplitZoneId, RideOffer | null> = {
      left: null,
      center: null,
      right: null,
    };
    let lastOffer: RideOffer | null = null;
    let lastCalc: RideCalculation | null = null;
    let has99Offer = false;

    zones.forEach((zId) => {
      const offer: RideOffer = {
        ...createSimulatedRide(automation.splitZones[zId]),
        zoneId: zId,
      };
      if (offer.app === '99') has99Offer = true;
      const calc = calculateRideMetrics(offer, settings);
      nextOffers[zId] = offer;
      appendToHistory(offer, calc);
      lastOffer = offer;
      lastCalc = calc;
    });

    setSplitOffers(nextOffers);
    if (lastOffer && lastCalc) {
      notifyRideOffer(lastOffer, lastCalc);
    }
    const pauseSec = has99Offer ? Math.max(10, automation.pauseOnRideSec) : automation.pauseOnRideSec;
    setPauseRemainingMs(pauseSec * 1000);
  }, [
    appendToHistory,
    automation.pauseOnRideSec,
    automation.splitZones,
    deviceLayout,
    notifyRideOffer,
    settings,
  ]);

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
            const isSingleMode = deviceLayout === 'phone' || deviceLayout === 'tablet_1';
            if (isSingleMode && activeOffer && activeCalc) {
              appendToHistory(activeOffer, activeCalc, 'expired');
              setActiveOffer(null);
            } else if (!isSingleMode) {
              const activeZones: SplitZoneId[] =
                deviceLayout === 'split_2' ? ['left', 'right'] : ['left', 'center', 'right'];
              activeZones.forEach((zId) => {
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

      const isSingleMode = deviceLayout === 'phone' || deviceLayout === 'tablet_1';
      const activeZones: SplitZoneId[] =
        deviceLayout === 'split_2' ? ['left', 'right'] : ['left', 'center', 'right'];
      const safeClickerZone: SplitZoneId = activeZones.includes(automation.activeClickerZone)
        ? automation.activeClickerZone
        : 'left';

      const clickerBlockedByOffer = isSingleMode
        ? Boolean(activeOffer)
        : automation.pauseTriggerScope === 'any_zone'
          ? activeZones.some((zId) => Boolean(splitOffers[zId]))
          : Boolean(splitOffers[safeClickerZone]);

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
          if (isSingleMode) {
            triggerRideOffer(selectedApp);
          } else {
            const targetZone =
              cycleCounterRef.current % 6 === 0
                ? activeZones[Math.floor(Math.random() * activeZones.length)]
                : safeClickerZone;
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
    const activeZones: SplitZoneId[] =
      deviceLayout === 'split_2' ? ['left', 'right'] : ['left', 'center', 'right'];
    appendToHistory(offer, calc, 'accepted');
    setSplitOffers((prev) => {
      const next = { ...prev, [zoneId]: null };
      const stillAny = activeZones.some((zId) => Boolean(next[zId]));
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
    const activeZones: SplitZoneId[] =
      deviceLayout === 'split_2' ? ['left', 'right'] : ['left', 'center', 'right'];
    appendToHistory(offer, calc, 'rejected');
    setSplitOffers((prev) => {
      const next = { ...prev, [zoneId]: null };
      const stillAny = activeZones.some((zId) => Boolean(next[zId]));
      if (!stillAny || zoneId === automation.activeClickerZone) {
        setPauseRemainingMs(0);
      }
      return next;
    });
  };

  const handleAiRideDetected = useCallback(
    (offer: RideOffer, calc: RideCalculation) => {
      appendToHistory(offer, calc);
      notifyRideOffer(offer, calc);
      if (automation.enabled) {
        const pauseSec = offer.app === '99' ? Math.max(10, automation.pauseOnRideSec) : automation.pauseOnRideSec;
        setPauseRemainingMs(pauseSec * 1000);
      }
    },
    [appendToHistory, automation.enabled, automation.pauseOnRideSec, notifyRideOffer]
  );

  const handleSeedSampleHistory = useCallback(() => {
    const now = new Date();
    const samples: Array<{
      app: Exclude<RideApp, 'Outro'>;
      dayOffset: number;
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
      { app: 'Uber', dayOffset: 0, hour: 8, origin: 'Av. Paulista, 1374 · Bela Vista', dest: 'Rua Funchal, 418 · Vila Olímpia', fare: 26.8, pKm: 0.8, pMin: 3, tKm: 6.4, tMin: 16, rating: '4.94' },
      { app: '99', dayOffset: 0, hour: 9, origin: 'Av. Paulista, 900 · Bela Vista', dest: 'Rua Augusta, 1900 · Jardins', fare: 17.5, pKm: 0.6, pMin: 2, tKm: 3.4, tMin: 11, rating: '4.89' },
      { app: 'InDrive', dayOffset: 0, hour: 13, origin: 'Shopping Eldorado · Pinheiros', dest: 'Av. Faria Lima, 3477 · Itaim Bibi', fare: 21.9, pKm: 0.7, pMin: 3, tKm: 4.9, tMin: 13, rating: '4.96' },
      { app: '99', dayOffset: 0, hour: 18, origin: 'Rua Funchal, 200 · Vila Olímpia', dest: 'Aeroporto de Congonhas · Congonhas', fare: 34.5, pKm: 1.1, pMin: 4, tKm: 8.6, tMin: 20, rating: '4.95' },
      { app: 'Uber', dayOffset: 0, hour: 18, origin: 'Rua Gomes de Carvalho · Vila Olímpia', dest: 'Parque Ibirapuera · Moema', fare: 22.4, pKm: 0.8, pMin: 3, tKm: 4.7, tMin: 13, rating: '4.92' },
      { app: 'InDrive', dayOffset: 0, hour: 19, origin: 'Aeroporto de Congonhas · Congonhas', dest: 'Alameda Santos, 960 · Jardins', fare: 36.0, pKm: 0.5, pMin: 2, tKm: 9.2, tMin: 21, rating: '4.97' },
      { app: 'Uber', dayOffset: -1, hour: 7, origin: 'Rua Augusta, 2100 · Jardins', dest: 'Estação Vila Mariana · Vila Mariana', fare: 24.5, pKm: 0.9, pMin: 3, tKm: 6.1, tMin: 14, rating: '4.90' },
      { app: '99', dayOffset: -1, hour: 17, origin: 'Av. Rebouças, 2400 · Pinheiros', dest: 'Av. Paulista, 1800 · Bela Vista', fare: 25.0, pKm: 0.9, pMin: 4, tKm: 5.2, tMin: 16, rating: '4.88' },
      { app: 'InDrive', dayOffset: -1, hour: 21, origin: 'Av. Brigadeiro Luís Antônio · Bela Vista', dest: 'Shopping Eldorado · Pinheiros', fare: 24.0, pKm: 1.0, pMin: 4, tKm: 5.8, tMin: 15, rating: '4.91' },
      { app: '99', dayOffset: -1, hour: 23, origin: 'Rua Joaquim Floriano · Itaim Bibi', dest: 'Rua Vergueiro, 3100 · Vila Mariana', fare: 27.2, pKm: 1.0, pMin: 3, tKm: 7.2, tMin: 16, rating: '4.86' },
    ];

    const generated: AnalyzedRideRecord[] = samples.map((s, idx) => {
      const ts = new Date(now);
      ts.setDate(ts.getDate() + s.dayOffset);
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

    setHistory((prev) => dedupeRideRecords([...generated, ...prev]).slice(0, 120));
  }, [settings]);

  const periodRecords = useMemo(
    () => filterRecordsByPeriod(history, kpiPeriod),
    [history, kpiPeriod]
  );

  const kpis = useMemo(
    () => computeWeightedStats(periodRecords),
    [periodRecords]
  );

  const daySummaries = useMemo(
    () => buildDayComparisonSummaries(history),
    [history]
  );

  const todaySummary = useMemo(
    () => daySummaries.find((d) => d.dayKey === todayDayKey()) ?? null,
    [daySummaries]
  );
  const yesterdaySummary = useMemo(
    () => daySummaries.find((d) => d.dayKey === yesterdayDayKey()) ?? null,
    [daySummaries]
  );

  const navItems: Array<{ id: WorkspaceTab; label: string }> = [
    { id: 'simulator', label: 'Simulador' },
    { id: 'ocr', label: 'Leitor IA' },
    { id: 'heatmap', label: 'Mapa de Calor' },
    { id: 'history', label: 'Histórico' },
    { id: 'android', label: 'Auditoria & Android' },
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
              onClick={() => setIsCloudModalOpen(true)}
              className="inline-flex items-center gap-1.5 px-3 h-[38px] rounded-xl border border-emerald-500/30 bg-emerald-500/10 hover:bg-emerald-500/20 text-emerald-700 dark:text-emerald-300 text-xs font-semibold transition-colors cursor-pointer"
              title="Cadastro na Nuvem e Resgate de Conta"
              aria-label="Nuvem e Resgate de Conta"
            >
              <Cloud className="w-4 h-4 text-emerald-600 dark:text-emerald-400" />
              <span className="hidden sm:inline">Nuvem</span>
            </button>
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
              Adapta-se automaticamente a celular ou tablet em tela única, dividida em 2 ou dividida em 3 partes (99, Uber e InDrive), com clicador isolado e pausa de 10s.
            </p>
          </div>

          <div className="flex flex-wrap items-center gap-2.5">
            {activeTab === 'simulator' && (
              <div
                className="inline-flex flex-wrap p-1 rounded-xl border border-slate-200 dark:border-slate-800 bg-white dark:bg-slate-900 gap-0.5"
                role="tablist"
                aria-label="Modo de dispositivo"
              >
                <button
                  type="button"
                  role="tab"
                  aria-selected={autoLayout}
                  onClick={() => {
                    setAutoLayout(true);
                    setDeviceLayout(detectDeviceLayout());
                    setPauseRemainingMs(0);
                  }}
                  title="Ajusta automaticamente conforme o tamanho da tela do celular ou tablet"
                  className={`px-2.5 py-1.5 rounded-lg text-xs font-semibold transition-colors whitespace-nowrap ${
                    autoLayout
                      ? 'bg-slate-900 text-white dark:bg-slate-100 dark:text-slate-950'
                      : 'text-slate-600 dark:text-slate-400 hover:text-slate-900 dark:hover:text-white'
                  }`}
                >
                  Auto
                </button>
                <button
                  type="button"
                  role="tab"
                  aria-selected={!autoLayout && deviceLayout === 'phone'}
                  onClick={() => {
                    setAutoLayout(false);
                    setDeviceLayout('phone');
                    setPauseRemainingMs(0);
                  }}
                  className={`px-2.5 py-1.5 rounded-lg text-xs font-semibold inline-flex items-center gap-1 transition-colors whitespace-nowrap ${
                    deviceLayout === 'phone'
                      ? 'bg-emerald-600 text-white'
                      : 'text-slate-600 dark:text-slate-400 hover:text-slate-900 dark:hover:text-white'
                  }`}
                >
                  <Smartphone className="w-3.5 h-3.5" />
                  Celular 1
                </button>
                <button
                  type="button"
                  role="tab"
                  aria-selected={!autoLayout && deviceLayout === 'tablet_1'}
                  onClick={() => {
                    setAutoLayout(false);
                    setDeviceLayout('tablet_1');
                    setPauseRemainingMs(0);
                  }}
                  className={`px-2.5 py-1.5 rounded-lg text-xs font-semibold inline-flex items-center gap-1 transition-colors whitespace-nowrap ${
                    deviceLayout === 'tablet_1'
                      ? 'bg-emerald-600 text-white'
                      : 'text-slate-600 dark:text-slate-400 hover:text-slate-900 dark:hover:text-white'
                  }`}
                >
                  <Tablet className="w-3.5 h-3.5" />
                  Tablet 1
                </button>
                <button
                  type="button"
                  role="tab"
                  aria-selected={!autoLayout && deviceLayout === 'split_2'}
                  onClick={() => {
                    setAutoLayout(false);
                    setDeviceLayout('split_2');
                    setPauseRemainingMs(0);
                  }}
                  className={`px-2.5 py-1.5 rounded-lg text-xs font-semibold inline-flex items-center gap-1 transition-colors whitespace-nowrap ${
                    deviceLayout === 'split_2'
                      ? 'bg-emerald-600 text-white'
                      : 'text-slate-600 dark:text-slate-400 hover:text-slate-900 dark:hover:text-white'
                  }`}
                >
                  <Columns2 className="w-3.5 h-3.5" />
                  Dividida 2
                </button>
                <button
                  type="button"
                  role="tab"
                  aria-selected={!autoLayout && deviceLayout === 'tablet_3'}
                  onClick={() => {
                    setAutoLayout(false);
                    setDeviceLayout('tablet_3');
                    setPauseRemainingMs(0);
                  }}
                  className={`px-2.5 py-1.5 rounded-lg text-xs font-semibold inline-flex items-center gap-1 transition-colors whitespace-nowrap ${
                    deviceLayout === 'tablet_3'
                      ? 'bg-emerald-600 text-white'
                      : 'text-slate-600 dark:text-slate-400 hover:text-slate-900 dark:hover:text-white'
                  }`}
                >
                  <Tablet className="w-3.5 h-3.5" />
                  Tablet 3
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
            {deviceLayout === 'tablet_3' || deviceLayout === 'split_2' ? (
              <div className="space-y-6">
                <div
                  onPointerDownCapture={handleSimulatorScreenTouch}
                  className="rounded-2xl border border-slate-200 dark:border-slate-800 bg-white dark:bg-slate-900 p-4 sm:p-5"
                >
                  <TabletSplitSimulator
                    paneCount={deviceLayout === 'split_2' ? 2 : 3}
                    orientation={split2Orientation}
                    onChangeOrientation={setSplit2Orientation}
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
            ) : deviceLayout === 'tablet_1' ? (
              <div className="space-y-6">
                <div
                  onPointerDownCapture={handleSimulatorScreenTouch}
                  className="rounded-2xl border border-slate-200 dark:border-slate-800 bg-white dark:bg-slate-900 p-4 sm:p-5"
                >
                  <DriverPhoneSimulator
                    deviceVariant="tablet_1"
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
                  className="lg:col-span-5 rounded-2xl border border-slate-200 dark:border-slate-800 bg-white dark:bg-slate-900 p-4 sm:p-5"
                >
                  <DriverPhoneSimulator
                    deviceVariant="phone"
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

            {/* Real Weighted Analytics Strip + Day Comparisons */}
            <section aria-label="Comparações do dia e resumo real" className="space-y-4">
              <div className="flex flex-wrap items-center justify-between gap-3">
                <div>
                  <h2 className="text-sm font-semibold text-slate-900 dark:text-white">
                    Comparações do Dia · Dados Reais
                  </h2>
                  <p className="text-xs text-slate-500 dark:text-slate-400">
                    Médias ponderadas por soma de ganhos ÷ tempo e km totais (sem repetições).
                  </p>
                </div>

                <div
                  className="inline-flex p-1 rounded-xl border border-slate-200 dark:border-slate-800 bg-white dark:bg-slate-900"
                  role="tablist"
                  aria-label="Período das comparações"
                >
                  {(
                    [
                      { id: 'today', label: 'Hoje' },
                      { id: 'yesterday', label: 'Ontem' },
                      { id: '7d', label: '7 dias' },
                      { id: 'all', label: 'Tudo' },
                    ] as Array<{ id: KpiPeriod; label: string }>
                  ).map((tab) => (
                    <button
                      key={tab.id}
                      type="button"
                      role="tab"
                      aria-selected={kpiPeriod === tab.id}
                      onClick={() => setKpiPeriod(tab.id)}
                      className={`px-3 py-1.5 rounded-lg text-xs font-semibold transition-colors whitespace-nowrap ${
                        kpiPeriod === tab.id
                          ? 'bg-emerald-600 text-white'
                          : 'text-slate-600 dark:text-slate-400 hover:text-slate-900 dark:hover:text-white'
                      }`}
                    >
                      {tab.label}
                    </button>
                  ))}
                </div>
              </div>

              <div className="grid grid-cols-2 lg:grid-cols-4 gap-4">
                <div className="rounded-2xl border border-slate-200 dark:border-slate-800 bg-white dark:bg-slate-900 p-4">
                  <p className="text-xs text-slate-500 dark:text-slate-400">
                    Corridas Analisadas
                  </p>
                  <p className="text-2xl font-bold font-mono tabular-nums text-slate-900 dark:text-white mt-1">
                    {kpis.analyzedCount}
                  </p>
                  <p className="text-[11px] font-mono tabular-nums text-slate-500 dark:text-slate-400 mt-1">
                    {kpis.acceptedCount} aceitas ·{' '}
                    {kpiPeriod === 'today'
                      ? 'Hoje'
                      : kpiPeriod === 'yesterday'
                        ? 'Ontem'
                        : kpiPeriod === '7d'
                          ? '7 dias'
                          : 'Total'}
                  </p>
                </div>

                <div className="rounded-2xl border border-slate-200 dark:border-slate-800 bg-white dark:bg-slate-900 p-4">
                  <p className="text-xs text-slate-500 dark:text-slate-400">
                    Taxa Semáforo Verde
                  </p>
                  <p className="text-2xl font-bold font-mono tabular-nums text-emerald-600 dark:text-emerald-400 mt-1">
                    {kpis.greenRate}%
                  </p>
                  <p className="text-[11px] font-mono tabular-nums text-slate-500 dark:text-slate-400 mt-1">
                    {kpis.greenCount} verdes de {kpis.analyzedCount}
                  </p>
                </div>

                <div className="rounded-2xl border border-slate-200 dark:border-slate-800 bg-white dark:bg-slate-900 p-4">
                  <p className="text-xs text-slate-500 dark:text-slate-400">
                    Média real por Hora
                  </p>
                  <p className="text-2xl font-bold font-mono tabular-nums text-slate-900 dark:text-white mt-1">
                    {formatBRL(kpis.avgPerHour)}
                    <span className="text-xs font-normal text-slate-400">/h</span>
                  </p>
                  <p className="text-[11px] font-mono tabular-nums text-slate-500 dark:text-slate-400 mt-1">
                    {Math.round(kpis.totalTimeMin)} min somados
                  </p>
                </div>

                <div className="rounded-2xl border border-slate-200 dark:border-slate-800 bg-white dark:bg-slate-900 p-4">
                  <p className="text-xs text-slate-500 dark:text-slate-400">
                    Média real por km
                  </p>
                  <p className="text-2xl font-bold font-mono tabular-nums text-slate-900 dark:text-white mt-1">
                    {formatBRL(kpis.avgPerKm)}
                    <span className="text-xs font-normal text-slate-400">/km</span>
                  </p>
                  <p className="text-[11px] font-mono tabular-nums text-slate-500 dark:text-slate-400 mt-1">
                    {kpis.totalKm.toFixed(1).replace('.', ',')} km · Bruto {formatBRL(kpis.totalFareBRL)}
                  </p>
                </div>
              </div>

              {/* Side-by-side Hoje vs Ontem real comparison + All Days dialog button */}
              <div className="rounded-2xl border border-slate-200 dark:border-slate-800 bg-white dark:bg-slate-900 p-4 flex flex-col sm:flex-row sm:items-center justify-between gap-4">
                <div className="grid grid-cols-1 sm:grid-cols-2 gap-4 flex-1">
                  <div className="space-y-0.5">
                    <p className="text-xs font-semibold text-emerald-600 dark:text-emerald-400">
                      Hoje
                    </p>
                    {todaySummary ? (
                      <p className="text-xs font-mono tabular-nums text-slate-700 dark:text-slate-200">
                        {todaySummary.analyzedCount} corridas ·{' '}
                        <strong>{formatBRL(todaySummary.avgPerHour)}/h</strong> ·{' '}
                        {formatBRL(todaySummary.avgPerKm)}/km · {todaySummary.greenRate}% verde
                      </p>
                    ) : (
                      <p className="text-xs text-slate-500 dark:text-slate-400">
                        Nenhuma corrida registrada hoje ainda.
                      </p>
                    )}
                  </div>

                  <div className="space-y-0.5">
                    <p className="text-xs font-semibold text-slate-700 dark:text-slate-300">
                      Ontem
                    </p>
                    {yesterdaySummary ? (
                      <p className="text-xs font-mono tabular-nums text-slate-700 dark:text-slate-200">
                        {yesterdaySummary.analyzedCount} corridas ·{' '}
                        <strong>{formatBRL(yesterdaySummary.avgPerHour)}/h</strong> ·{' '}
                        {formatBRL(yesterdaySummary.avgPerKm)}/km · {yesterdaySummary.greenRate}% verde
                      </p>
                    ) : (
                      <p className="text-xs text-slate-500 dark:text-slate-400">
                        Sem registros salvos ontem.
                      </p>
                    )}
                  </div>
                </div>

                <button
                  type="button"
                  onClick={() => setIsAllDaysDialogOpen(true)}
                  className="inline-flex items-center justify-center gap-1.5 px-3.5 py-2 rounded-xl border border-slate-200 dark:border-slate-700 bg-slate-50 dark:bg-slate-950 hover:bg-slate-100 dark:hover:bg-slate-800 text-xs font-semibold text-slate-800 dark:text-slate-200 whitespace-nowrap shrink-0 transition-colors"
                >
                  <CalendarDays className="w-3.5 h-3.5 text-emerald-500" />
                  Comparar todos os dias ({daySummaries.length})
                </button>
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
            riskAreaConfig={riskAreaConfig}
            onRiskAreaChange={handleRiskAreaChange}
            voiceEnabled={settings.voiceReadEnabled ?? true}
            voiceGender={settings.voiceGender ?? 'female'}
          />
        )}

        {activeTab === 'android' && <AndroidBlueprintPanel />}
      </main>

      {riskAlertBanner && (
        <div
          role="alert"
          className="fixed top-16 left-1/2 -translate-x-1/2 z-[1100] px-4 py-2.5 rounded-xl bg-rose-600 text-white text-xs sm:text-sm font-bold shadow-2xl border border-rose-300/60 flex items-center gap-2 max-w-[92vw]"
        >
          <span>⚠ {riskAlertBanner}</span>
          <button
            type="button"
            onClick={() => setRiskAlertBanner(null)}
            className="ml-1 px-1.5 py-0.5 rounded bg-rose-800/70 hover:bg-rose-800 text-[11px]"
          >
            OK
          </button>
        </div>
      )}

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
          <span>Auditoria</span>
        </button>
      </nav>

      <CloudAccountModal
        isOpen={isCloudModalOpen}
        onClose={() => setIsCloudModalOpen(false)}
        currentSettings={settings}
        onApplyCloudSettings={(cloudSettings) => {
          setSettings(cloudSettings);
          try {
            localStorage.setItem(STORAGE_SETTINGS_KEY, JSON.stringify(cloudSettings));
          } catch {
            // ignore
          }
        }}
      />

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

      {isAllDaysDialogOpen && (
        <div
          className="fixed inset-0 z-50 flex items-center justify-center bg-slate-950/70 backdrop-blur-xs p-4"
          onClick={() => setIsAllDaysDialogOpen(false)}
          role="dialog"
          aria-modal="true"
          aria-label="Comparativo entre dias"
        >
          <div
            className="w-full max-w-xl rounded-2xl border border-slate-200 dark:border-slate-800 bg-white dark:bg-slate-900 p-5 space-y-4 max-h-[82vh] flex flex-col shadow-xl"
            onClick={(e) => e.stopPropagation()}
          >
            <div className="flex items-center justify-between gap-3">
              <div>
                <h3 className="text-base font-bold text-slate-900 dark:text-white">
                  Comparativo Dia a Dia (Dados Reais)
                </h3>
                <p className="text-xs text-slate-500 dark:text-slate-400 mt-0.5">
                  Totais reais ponderados e sem corridas duplicadas em cada dia.
                </p>
              </div>
              <button
                type="button"
                onClick={() => setIsAllDaysDialogOpen(false)}
                className="w-8 h-8 rounded-lg border border-slate-200 dark:border-slate-700 flex items-center justify-center text-slate-500 hover:text-slate-900 dark:hover:text-white"
                aria-label="Fechar comparativo entre dias"
              >
                <X className="w-4 h-4" />
              </button>
            </div>

            <div className="overflow-y-auto space-y-2.5 pr-1">
              {daySummaries.length === 0 ? (
                <p className="text-xs text-slate-500 dark:text-slate-400 py-6 text-center">
                  Ainda não há corridas registradas para comparar os dias.
                </p>
              ) : (
                daySummaries.map((day) => (
                  <div
                    key={day.dayKey}
                    className="rounded-xl border border-slate-200 dark:border-slate-800 bg-slate-50 dark:bg-slate-950 p-3.5 flex flex-wrap items-center justify-between gap-2"
                  >
                    <div>
                      <p className="text-sm font-bold text-slate-900 dark:text-white">
                        {day.label}
                      </p>
                      <p className="text-[11px] font-mono tabular-nums text-slate-500 dark:text-slate-400">
                        {day.analyzedCount} corridas ({day.acceptedCount} aceitas) ·{' '}
                        {day.greenRate}% verde · {day.totalKm.toFixed(1).replace('.', ',')} km
                      </p>
                    </div>
                    <div className="text-right font-mono tabular-nums">
                      <p className="text-sm font-bold text-emerald-600 dark:text-emerald-400">
                        {formatBRL(day.avgPerHour)}/h · {formatBRL(day.avgPerKm)}/km
                      </p>
                      <p className="text-[11px] text-slate-500 dark:text-slate-400">
                        Bruto {formatBRL(day.totalFareBRL)} · Líq. {formatBRL(day.totalNetBRL)}
                      </p>
                    </div>
                  </div>
                ))
              )}
            </div>
          </div>
        </div>
      )}
    </div>
  );
}
