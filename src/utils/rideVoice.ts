import type { RideCalculation, RideOffer, VerdictLevel } from '../types/ride';

export const SAME_RIDE_ALERT_COOLDOWN_MS = 30_000;
export const SOFT_VOICE_RATE = 0.95;
export const SOFT_VOICE_PITCH = 0.94;
export const SOFT_VOICE_VOLUME = 0.92;

const recentSpeechByKey = new Map<string, number>();

export function buildRideIdentityKey(
  offer: Pick<
    RideOffer,
    'app' | 'fareBRL' | 'pickupDistanceKm' | 'tripDistanceKm' | 'originAddress' | 'destinationAddress'
  >
): string {
  const appKey = String(offer.app || 'Outro').trim().toLowerCase();
  const fareKey = (Number(offer.fareBRL) || 0).toFixed(2);
  const normOrigin = (offer.originAddress || '').trim().toLowerCase().replace(/\s+/g, ' ');
  const normDest = (offer.destinationAddress || '').trim().toLowerCase().replace(/\s+/g, ' ');
  const hasRealOrigin = normOrigin.length > 0 && !normOrigin.startsWith('embarque detectado');
  const hasRealDest = normDest.length > 0 && !normDest.startsWith('destino detectado');

  if (hasRealOrigin || hasRealDest) {
    return `${appKey}|${fareKey}|${normOrigin.slice(0, 36)}|${normDest.slice(0, 36)}`;
  }
  const totalKmKey = ((Number(offer.pickupDistanceKm) || 0) + (Number(offer.tripDistanceKm) || 0)).toFixed(1);
  return `${appKey}|${fareKey}|${totalKmKey}`;
}

export function formatFareForSpeech(fareBRL: number): string {
  const totalCents = Math.round(Math.max(0, Number(fareBRL) || 0) * 100);
  const reais = Math.floor(totalCents / 100);
  const centavos = totalCents % 100;
  const reaisLabel = reais === 1 ? '1 real' : `${reais} reais`;
  if (centavos === 0) return reaisLabel;
  if (centavos === 1) return `${reaisLabel} e 1 centavo`;
  return `${reaisLabel} e ${centavos} centavos`;
}

export function buildRideSpeechMessage(
  fareBRL: number,
  verdict: VerdictLevel,
  appName = ''
): string {
  const valueSpeech = formatFareForSpeech(fareBRL);
  const actionPhrase =
    verdict === 'green'
      ? `Aceitar corrida de ${valueSpeech}`
      : verdict === 'yellow'
        ? `Analisar corrida de ${valueSpeech}`
        : `Recusar corrida de ${valueSpeech}`;

  const trimmedApp = appName.trim();
  if (trimmedApp) {
    const prep = trimmedApp.toLowerCase().includes('indrive') ? 'do' : 'da';
    return `${actionPhrase} ${prep} ${trimmedApp}`;
  }
  return actionPhrase;
}

export function shouldAlertSameRide(
  rideKey: string,
  registry: Map<string, number>,
  nowMs = Date.now(),
  cooldownMs = SAME_RIDE_ALERT_COOLDOWN_MS
): boolean {
  for (const [key, ts] of registry.entries()) {
    if (nowMs - ts >= 60_000) {
      registry.delete(key);
    }
  }
  const lastAt = registry.get(rideKey) ?? 0;
  if (lastAt > 0 && nowMs - lastAt < cooldownMs) {
    return false;
  }
  registry.set(rideKey, nowMs);
  return true;
}

export type VoiceGenderPreference = 'female' | 'male';

function selectSofterPtBrVoice(
  voices: SpeechSynthesisVoice[],
  gender: VoiceGenderPreference = 'female'
): { voice: SpeechSynthesisVoice | null; matchedExplicitGender: boolean } {
  const ptVoices = voices.filter((v) => v.lang.toLowerCase().startsWith('pt'));
  if (ptVoices.length === 0) return { voice: null, matchedExplicitGender: false };

  const wantFemale = gender !== 'male';
  const femaleHints = [
    'female',
    'feminina',
    'mulher',
    'francisca',
    'luciana',
    'maria',
    'camila',
    'vitoria',
    'leticia',
    'mariana',
    'fernanda',
    'juliana',
    'amanda',
    'bianca',
    'gabriela',
    'thalita',
    '-fs-',
  ];
  const maleHints = [
    'male',
    'masculina',
    'homem',
    'daniel',
    'antonio',
    'felipe',
    'carlos',
    'fabio',
    'marcelo',
    'ricardo',
    'lucas',
    'mateus',
    'rafael',
    'thiago',
    'pedro',
    'bruno',
    'vitor',
    'gabriel',
    'heitor',
    'donato',
    'nicolau',
    '-ms-',
  ];

  const isMaleName = (nameLower: string) => maleHints.some((h) => nameLower.includes(h));
  const isFemaleName = (nameLower: string) =>
    femaleHints.some((h) => nameLower.includes(h)) && !isMaleName(nameLower);

  let best: SpeechSynthesisVoice | null = null;
  let bestScore = -Infinity;

  for (const v of ptVoices) {
    let score = 0;
    const langLower = v.lang.toLowerCase();
    const nameLower = v.name.toLowerCase();
    const voiceIsFemale = isFemaleName(nameLower);
    const voiceIsMale = isMaleName(nameLower);

    if (wantFemale) {
      if (voiceIsFemale) score += 250;
      if (voiceIsMale) score -= 200;
    } else {
      if (voiceIsMale) score += 250;
      if (voiceIsFemale) score -= 200;
    }

    if (langLower.includes('br')) score += 120;
    if (v.localService) score += 40;
    if (
      nameLower.includes('google') ||
      nameLower.includes('natural') ||
      nameLower.includes('neural') ||
      nameLower.includes('wavenet')
    ) {
      score += 55;
    }
    if (nameLower.includes('espeak') || nameLower.includes('compact')) {
      score -= 60;
    }
    if (score > bestScore) {
      bestScore = score;
      best = v;
    }
  }

  const chosenName = best?.name.toLowerCase() ?? '';
  const matchedExplicitGender = wantFemale ? isFemaleName(chosenName) : isMaleName(chosenName);
  return { voice: best, matchedExplicitGender };
}

export function speakSoftRideVerdict(
  offer: Pick<
    RideOffer,
    'app' | 'fareBRL' | 'pickupDistanceKm' | 'tripDistanceKm' | 'originAddress' | 'destinationAddress'
  >,
  calc: Pick<RideCalculation, 'verdict'>,
  options?: {
    enabled?: boolean;
    bypassCooldown?: boolean;
    nowMs?: number;
    voiceGender?: VoiceGenderPreference;
  }
): boolean {
  if (options?.enabled === false) return false;
  const nowMs = options?.nowMs ?? Date.now();
  const rideKey = buildRideIdentityKey(offer);

  if (!options?.bypassCooldown && !shouldAlertSameRide(rideKey, recentSpeechByKey, nowMs)) {
    return false;
  }

  if (typeof window === 'undefined' || !('speechSynthesis' in window)) {
    return false;
  }

  try {
    const synth = window.speechSynthesis;
    const gender: VoiceGenderPreference = options?.voiceGender === 'male' ? 'male' : 'female';
    const text = buildRideSpeechMessage(offer.fareBRL, calc.verdict, offer.app);
    const utterance = new SpeechSynthesisUtterance(text);
    utterance.lang = 'pt-BR';
    utterance.rate = SOFT_VOICE_RATE;
    utterance.volume = SOFT_VOICE_VOLUME;

    const { voice: chosenVoice, matchedExplicitGender } = selectSofterPtBrVoice(
      synth.getVoices(),
      gender
    );
    if (chosenVoice) {
      utterance.voice = chosenVoice;
    }
    utterance.pitch =
      gender === 'male'
        ? matchedExplicitGender
          ? 0.92
          : 0.78
        : 0.98;

    if (options?.bypassCooldown || !synth.speaking) {
      synth.cancel();
    }
    synth.speak(utterance);
    return true;
  } catch {
    return false;
  }
}

export const RISK_AREA_SPEECH_MESSAGE = 'Corrida em área de risco, analisar valor';

export function speakRiskAreaAlert(options?: {
  enabled?: boolean;
  rideKey?: string;
  bypassCooldown?: boolean;
  nowMs?: number;
  voiceGender?: VoiceGenderPreference;
}): boolean {
  if (options?.enabled === false) return false;
  const nowMs = options?.nowMs ?? Date.now();
  const riskKey = `risk|${options?.rideKey || 'default'}`;

  if (!options?.bypassCooldown && !shouldAlertSameRide(riskKey, recentSpeechByKey, nowMs)) {
    return false;
  }

  if (typeof window === 'undefined' || !('speechSynthesis' in window)) {
    return false;
  }

  try {
    const synth = window.speechSynthesis;
    const gender: VoiceGenderPreference = options?.voiceGender === 'male' ? 'male' : 'female';
    const utterance = new SpeechSynthesisUtterance(RISK_AREA_SPEECH_MESSAGE);
    utterance.lang = 'pt-BR';
    utterance.rate = SOFT_VOICE_RATE;
    utterance.volume = SOFT_VOICE_VOLUME;

    const { voice: chosenVoice, matchedExplicitGender } = selectSofterPtBrVoice(
      synth.getVoices(),
      gender
    );
    if (chosenVoice) {
      utterance.voice = chosenVoice;
    }
    utterance.pitch =
      gender === 'male'
        ? matchedExplicitGender
          ? 0.92
          : 0.78
        : 0.98;

    // Enfileira logo após a fala do veredito para não cortar o valor da corrida
    synth.speak(utterance);
    return true;
  } catch {
    return false;
  }
}

