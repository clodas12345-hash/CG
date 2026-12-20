export type RideApp = 'Uber' | '99' | 'InDrive' | 'Outro';

export type VerdictLevel = 'green' | 'yellow' | 'red';

export type AutomationMode = 'tap' | 'swipe_down' | 'alternate';

export type DeviceLayoutMode = 'phone' | 'tablet_3';

export type SplitZoneId = 'left' | 'center' | 'right';

export interface SplitZoneAssignment {
  left: Exclude<RideApp, 'Outro'>;
  center: Exclude<RideApp, 'Outro'>;
  right: Exclude<RideApp, 'Outro'>;
}

export interface DriverSettings {
  minPerKmGreen: number;
  minPerKmYellow: number;
  minPerHourGreen: number;
  minPerHourYellow: number;
  costPerKm: number;
  fuelPricePerLiter: number;
  kmPerLiter: number;
  maintenancePerKm: number;
  evaluateOn: 'gross' | 'net';
}

export interface AutomationConfig {
  enabled: boolean;
  mode: AutomationMode;
  intervalSec: number;
  pauseOnRideSec: number;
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
}
