export type RideApp = 'Uber' | '99' | 'InDrive' | 'Waze' | 'Outro';

export type SplitApp = 'Uber' | '99' | 'InDrive' | 'Waze' | 'Outro';

export type VerdictLevel = 'green' | 'yellow' | 'red';

export type AutomationMode = 'tap' | 'swipe_down' | 'alternate';

export type DeviceLayoutMode = 'phone' | 'tablet_1' | 'split_2' | 'tablet_3';

export type Split2Orientation = 'horizontal' | 'vertical';

export type SplitZoneId = 'left' | 'center' | 'right';

export interface SplitZoneAssignment {
  left: SplitApp;
  center: SplitApp;
  right: SplitApp;
}

export type VehicleType = 'combustion' | 'hybrid' | 'electric';

export interface DriverSettings {
  minPerKmGreen: number;
  minPerKmYellow: number;
  minPerHourGreen: number;
  minPerHourYellow: number;
  vehicleType?: VehicleType;
  costPerKm: number;
  fuelPricePerLiter: number;
  kmPerLiter: number;
  maintenancePerKm: number;
  hybridKmPerLiter?: number;
  hybridMaintenancePerKm?: number;
  hybridElectricSharePct?: number;
  electricityPricePerKwh?: number;
  electricKmPerKwh?: number;
  electricMaintenancePerKm?: number;
  voiceReadEnabled?: boolean;
  voiceGender?: 'female' | 'male';
  evaluateOn: 'gross' | 'net';
}

export interface AutomationConfig {
  enabled: boolean;
  mode: AutomationMode;
  intervalSec: number;
  pauseOnRideSec: number;
  pauseOnTouchSec?: number;
  tapXPercent: number;
  tapYPercent: number;
  autoSimulateRides: boolean;
  activeClickerZone: SplitZoneId;
  pauseTriggerScope: 'clicker_zone_only' | 'any_zone';
  splitZones: SplitZoneAssignment;
  tapDurationMs?: number;
  swipeDurationMs?: number;
  stepDelayMs?: number;
  loopDelayMs?: number;
  stopMode?: 'infinite' | 'cycles';
  maxCycles?: number;
}

export interface RideOffer {
  id: string;
  app: RideApp;
  category: string;
  fareBRL: number;
  pickupDistanceKm: number;
  pickupTimeMin: number;
  tripDistanceKm: number;
  tripTimeMin: number;
  originAddress: string;
  destinationAddress: string;
  originRegion?: string;
  destinationRegion?: string;
  passengerRating: string;
  passengerTrips?: string;
  paymentBadge?: string;
  stopsCount?: number;
  appDisplayedPerKm?: number;
  dynamicBoost: string;
  source: 'simulator' | 'ai_screenshot' | 'ai_live_capture' | 'manual';
  zoneId?: SplitZoneId;
  confidenceNote?: string;
  timestamp: number;
}

export interface RideCalculation {
  totalDistanceKm: number;
  totalTimeMin: number;
  grossPerKm: number;
  tripOnlyPerKm: number;
  grossPerHour: number;
  estimatedCostBRL: number;
  netProfitBRL: number;
  netPerKm: number;
  netPerHour: number;
  verdict: VerdictLevel;
  verdictLabel: string;
  verdictReason: string;
}

export interface AnalyzedRideRecord {
  offer: RideOffer;
  calc: RideCalculation;
  decision?: 'accepted' | 'rejected' | 'expired';
  autoAccepted?: boolean;
  autoAcceptReason?: string;
}

export type HexTierId = 'a' | 'b' | 'z' | 'c' | 'd' | 'e';
// 'a' = 500 m² exato | 'b' = 150 m | 'z' = 500 m | 'c' = 1 km | 'd' = 2,5 km | 'e' = 6 km (Macro)

export type HexGridMode = 'auto' | HexTierId;

export type AutoAcceptRegionMode = 'origin' | 'dest' | 'either' | 'both';

export interface AutoAcceptConfig {
  enabled: boolean;
  scheduleEnabled: boolean;
  scheduleStart: string;
  scheduleEnd: string;
  scheduleRegionOnly: boolean;
  minPerKm: number;
  minPerHour: number;
  minFareBRL: number;
  minRating: number;
  requireRegion: boolean;
  regionMode: AutoAcceptRegionMode;
  apps: {
    Uber: boolean;
    '99': boolean;
    InDrive: boolean;
  };
  gridMode: HexGridMode;
  preferredHexKeys: string[];
}

export const DEFAULT_AUTO_ACCEPT_CONFIG: AutoAcceptConfig = {
  enabled: false,
  scheduleEnabled: false,
  scheduleStart: '18:00',
  scheduleEnd: '22:00',
  scheduleRegionOnly: false,
  minPerKm: 2.5,
  minPerHour: 60,
  minFareBRL: 15,
  minRating: 4.7,
  requireRegion: true,
  regionMode: 'either',
  apps: {
    Uber: true,
    '99': true,
    InDrive: true,
  },
  gridMode: 'auto',
  preferredHexKeys: [],
};

export type RiskAlertMode = 'either' | 'origin' | 'dest';

export interface RiskAreaConfig {
  enabled: boolean;
  alertMode: RiskAlertMode;
  gridMode: HexGridMode;
  riskHexKeys: string[];
}

export const DEFAULT_RISK_AREA_CONFIG: RiskAreaConfig = {
  enabled: true,
  alertMode: 'either',
  gridMode: 'auto',
  riskHexKeys: [],
};

