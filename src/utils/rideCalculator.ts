import type {
  DriverSettings,
  RideApp,
  RideCalculation,
  RideOffer,
  VerdictLevel,
} from '../types/ride';

export const DEFAULT_DRIVER_SETTINGS: DriverSettings = {
  minPerKmGreen: 2.0,
  minPerKmYellow: 1.5,
  minPerHourGreen: 45.0,
  minPerHourYellow: 32.0,
  vehicleType: 'combustion',
  costPerKm: 0.65,
  fuelPricePerLiter: 5.89,
  kmPerLiter: 11.5,
  maintenancePerKm: 0.14,
  hybridKmPerLiter: 18.5,
  hybridMaintenancePerKm: 0.11,
  hybridElectricSharePct: 0,
  electricityPricePerKwh: 0.85,
  electricKmPerKwh: 6.8,
  electricMaintenancePerKm: 0.07,
  voiceReadEnabled: true,
  voiceGender: 'female',
  evaluateOn: 'gross',
};

export function computeVehicleBreakdown(settings: DriverSettings): {
  vehicleType: 'combustion' | 'hybrid' | 'electric';
  energyPerKm: number;
  maintenancePerKm: number;
  totalPerKm: number;
} {
  const vType = settings.vehicleType ?? 'combustion';
  const fuelPrice = Math.max(0, Number(settings.fuelPricePerLiter) || 0);
  const combKmL = Math.max(0.5, Number(settings.kmPerLiter) || 11.5);
  const hybKmL = Math.max(0.5, Number(settings.hybridKmPerLiter ?? 18.5) || 18.5);
  const kwhPrice = Math.max(0, Number(settings.electricityPricePerKwh ?? 0.85) || 0);
  const elecEff = Math.max(0.5, Number(settings.electricKmPerKwh ?? 6.8) || 6.8);

  let energyPerKm = 0;
  let maintenancePerKm = 0;

  if (vType === 'electric') {
    energyPerKm = kwhPrice / elecEff;
    maintenancePerKm = Math.max(0, Number(settings.electricMaintenancePerKm ?? 0.07) || 0);
  } else if (vType === 'hybrid') {
    const share = Math.max(0, Math.min(100, Number(settings.hybridElectricSharePct ?? 0) || 0)) / 100;
    energyPerKm = share * (kwhPrice / elecEff) + (1 - share) * (fuelPrice / hybKmL);
    maintenancePerKm = Math.max(0, Number(settings.hybridMaintenancePerKm ?? 0.11) || 0);
  } else {
    energyPerKm = fuelPrice / combKmL;
    maintenancePerKm = Math.max(0, Number(settings.maintenancePerKm) || 0);
  }

  const totalPerKm = Math.round((energyPerKm + maintenancePerKm) * 100) / 100;
  return { vehicleType: vType, energyPerKm, maintenancePerKm, totalPerKm };
}

export function calculateRideMetrics(
  offer: Pick<
    RideOffer,
    'fareBRL' | 'pickupDistanceKm' | 'pickupTimeMin' | 'tripDistanceKm' | 'tripTimeMin'
  >,
  settings: DriverSettings
): RideCalculation {
  const safeFare = Math.max(0, Number(offer.fareBRL) || 0);
  const pickupKm = Math.max(0, Number(offer.pickupDistanceKm) || 0);
  const pickupMin = Math.max(0, Number(offer.pickupTimeMin) || 0);
  const tripKm = Math.max(0, Number(offer.tripDistanceKm) || 0);
  const tripMin = Math.max(0, Number(offer.tripTimeMin) || 0);

  const totalDistanceKm = pickupKm + tripKm;
  const totalTimeMin = pickupMin + tripMin;

  const grossPerKm = totalDistanceKm > 0 ? safeFare / totalDistanceKm : 0;
  const tripOnlyPerKm = tripKm > 0 ? safeFare / tripKm : 0;
  const grossPerHour = totalTimeMin > 0 ? (safeFare / totalTimeMin) * 60 : 0;

  const activeCostPerKm = settings.vehicleType
    ? computeVehicleBreakdown(settings).totalPerKm
    : Math.max(0, settings.costPerKm);
  const estimatedCostBRL = totalDistanceKm * activeCostPerKm;
  const netProfitBRL = safeFare - estimatedCostBRL;
  const netPerKm = totalDistanceKm > 0 ? netProfitBRL / totalDistanceKm : 0;
  const netPerHour = totalTimeMin > 0 ? (netProfitBRL / totalTimeMin) * 60 : 0;

  const refPerKm = settings.evaluateOn === 'net' ? netPerKm : grossPerKm;
  const refPerHour = settings.evaluateOn === 'net' ? netPerHour : grossPerHour;

  let verdict: VerdictLevel = 'yellow';
  let verdictLabel = 'Avaliar · Média';
  let verdictReason = 'Dentro da faixa intermediária das suas metas.';

  if (
    refPerKm >= settings.minPerKmGreen &&
    refPerHour >= settings.minPerHourGreen
  ) {
    verdict = 'green';
    verdictLabel = 'Ótima · Aceitar';
    verdictReason = `Supera R$ ${settings.minPerKmGreen.toFixed(2)}/km e R$ ${settings.minPerHourGreen.toFixed(0)}/h.`;
  } else if (
    refPerKm < settings.minPerKmYellow ||
    refPerHour < settings.minPerHourYellow
  ) {
    verdict = 'red';
    verdictLabel = 'Ruim · Recusar';
    if (refPerKm < settings.minPerKmYellow && refPerHour < settings.minPerHourYellow) {
      verdictReason = 'Abaixo do mínimo por km e por hora.';
    } else if (refPerKm < settings.minPerKmYellow) {
      verdictReason = `R$/km abaixo do piso de R$ ${settings.minPerKmYellow.toFixed(2)}/km.`;
    } else {
      verdictReason = `R$/hora abaixo do piso de R$ ${settings.minPerHourYellow.toFixed(0)}/h.`;
    }
  } else {
    verdict = 'yellow';
    verdictLabel = 'Avaliar · Média';
    verdictReason = 'Um ou ambos os indicadores estão na zona de atenção.';
  }

  return {
    totalDistanceKm,
    totalTimeMin,
    grossPerKm,
    tripOnlyPerKm,
    grossPerHour,
    estimatedCostBRL,
    netProfitBRL,
    netPerKm,
    netPerHour,
    verdict,
    verdictLabel,
    verdictReason,
  };
}

export function formatBRL(value: number): string {
  return value.toLocaleString('pt-BR', {
    style: 'currency',
    currency: 'BRL',
    minimumFractionDigits: 2,
    maximumFractionDigits: 2,
  });
}

const SAMPLE_ROUTES: Array<{
  origin: string;
  dest: string;
  pickupKm: number;
  pickupMin: number;
  tripKm: number;
  tripMin: number;
  fareMin: number;
  fareMax: number;
  boost?: string;
}> = [
  {
    origin: 'Av. Paulista, 1374 · Bela Vista',
    dest: 'Rua Funchal, 418 · Vila Olímpia',
    pickupKm: 0.7,
    pickupMin: 3,
    tripKm: 6.4,
    tripMin: 16,
    fareMin: 19.5,
    fareMax: 27.9,
    boost: '+R$ 4,50',
  },
  {
    origin: 'Shopping Eldorado · Pinheiros',
    dest: 'Terminal Barra Funda · Oeste',
    pickupKm: 1.9,
    pickupMin: 6,
    tripKm: 8.8,
    tripMin: 24,
    fareMin: 13.8,
    fareMax: 17.2,
  },
  {
    origin: 'Aeroporto de Congonhas · Portão 2',
    dest: 'Alameda Santos, 960 · Cerqueira César',
    pickupKm: 0.5,
    pickupMin: 2,
    tripKm: 9.2,
    tripMin: 21,
    fareMin: 26.0,
    fareMax: 34.8,
    boost: '1.4x Dinâmico',
  },
  {
    origin: 'Rua Augusta, 2100 · Jardins',
    dest: 'Parque Ibirapuera · Portão 3',
    pickupKm: 1.1,
    pickupMin: 4,
    tripKm: 4.5,
    tripMin: 13,
    fareMin: 12.4,
    fareMax: 16.9,
  },
  {
    origin: 'Av. Rebouças, 3050 · Pinheiros',
    dest: 'Centro Empresarial · Santo Amaro',
    pickupKm: 3.4,
    pickupMin: 11,
    tripKm: 11.2,
    tripMin: 29,
    fareMin: 18.5,
    fareMax: 23.4,
  },
  {
    origin: 'Estação Vila Mariana · Metrô',
    dest: 'Rua Vergueiro, 3185 · Paraíso',
    pickupKm: 0.6,
    pickupMin: 2,
    tripKm: 3.1,
    tripMin: 9,
    fareMin: 10.9,
    fareMax: 14.2,
    boost: '+R$ 2,00',
  },
];

export const APP_CATEGORIES: Record<Exclude<RideApp, 'Outro'>, string[]> = {
  Uber: ['Uber X', 'Priority', 'Comfort', 'Black', 'Green'],
  '99': [
    'Pop',
    'Pop Express',
    'Plus',
    'Negocia',
    '99 Turbo',
    '99 Poupa',
    '99 Eletric Pro',
    '99 Moto',
    '99 Entrega',
    '99 Táxi',
    '99 Comfort',
    '99 Mulher',
  ],
  InDrive: ['InDrive Carro', 'Oferta Passageiro', 'InDrive Conforto'],
  Waze: ['Navegação'],
};

export const ALL_MAIN_CATEGORIES: string[] = [
  'Pop',
  'Pop Express',
  'Plus',
  'Negocia',
  '99 Turbo',
  '99 Poupa',
  '99 Eletric Pro',
  '99 Moto',
  '99 Entrega',
  '99 Táxi',
  '99 Comfort',
  '99 Mulher',
  'Uber X',
  'Priority',
  'Comfort',
  'Black',
  'Green',
];

export function extractRegion(address: string): string {
  if (!address) return 'Centro';
  const parts = address.split('·');
  if (parts.length > 1) {
    return parts[parts.length - 1].trim() || 'Centro';
  }
  const dashParts = address.split('-');
  if (dashParts.length > 1) {
    const candidate = dashParts[dashParts.length - 1].split(',')[0].trim();
    if (candidate.length >= 3) return candidate;
  }
  return address.split(',')[0].trim().slice(0, 24) || 'Centro';
}

export function createSimulatedRide(preferredApp?: RideApp): RideOffer {
  const apps: Array<Exclude<RideApp, 'Outro' | 'Waze'>> = ['99', 'Uber', 'InDrive'];
  const app = (preferredApp && preferredApp !== 'Outro' && preferredApp !== 'Waze')
    ? preferredApp
    : apps[Math.floor(Math.random() * apps.length)];
  const route = SAMPLE_ROUTES[Math.floor(Math.random() * SAMPLE_ROUTES.length)];
  const categories = APP_CATEGORIES[app];
  const category = categories[Math.floor(Math.random() * categories.length)];
  const fare =
    route.fareMin + Math.random() * (route.fareMax - route.fareMin);
  const roundedFare = Math.round(fare * 10) / 10;

  return {
    id: `sim_${Date.now()}_${Math.random().toString(36).slice(2, 7)}`,
    app,
    category,
    fareBRL: roundedFare,
    pickupDistanceKm: route.pickupKm,
    pickupTimeMin: route.pickupMin,
    tripDistanceKm: route.tripKm,
    tripTimeMin: route.tripMin,
    originAddress: route.origin,
    destinationAddress: route.dest,
    originRegion: extractRegion(route.origin),
    destinationRegion: extractRegion(route.dest),
    passengerRating: (4.76 + Math.random() * 0.22).toFixed(2),
    dynamicBoost: route.boost ?? '',
    source: 'simulator',
    timestamp: Date.now(),
  };
}
