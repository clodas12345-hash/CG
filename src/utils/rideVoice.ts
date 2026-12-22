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
      ? `aceitar corrida no valor de ${valueSpeech}`
      : verdict === 'yellow'
        ? `analisar corrida no valor de ${valueSpeech}`
        : `recusar corrida no valor de ${valueSpeech}`;

  const trimmedApp = appName.trim();
  if (trimmedApp) {
    return `${trimmedApp}, ${actionPhrase}`;
  }
  return actionPhrase.charAt(0).toUpperCase() + actionPhrase.slice(1);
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

function selectSofterPtBrVoice(voices: SpeechSynthesisVoice[]): SpeechSynthesisVoice | null {
  const ptVoices = voices.filter((v) => v.lang.toLowerCase().startsWith('pt'));
  if (ptVoices.length === 0) return null;

  let best: SpeechSynthesisVoice | null = null;
  let bestScore = -Infinity;

  for (const v of ptVoices) {
    let score = 0;
    const langLower = v.lang.toLowerCase();
    const nameLower = v.name.toLowerCase();
    if (langLower.includes('br')) score += 120;
    if (v.localService) score += 40;
    if (
      nameLower.includes('google') ||
      nameLower.includes('natural') ||
      nameLower.includes('neural') ||
      nameLower.includes('francisca') ||
      nameLower.includes('luciana') ||
      nameLower.includes('maria') ||
      nameLower.includes('camila') ||
      nameLower.includes('vitoria')
    ) {
      score += 45;
    }
    if (nameLower.includes('daniel') || nameLower.includes('male') || nameLower.includes('espeak')) {
      score -= 20;
    }
    if (score > bestScore) {
      bestScore = score;
      best = v;
    }
  }
  return best;
}

export function speakSoftRideVerdict(
  offer: Pick<
    RideOffer,
    'app' | 'fareBRL' | 'pickupDistanceKm' | 'tripDistanceKm' | 'originAddress' | 'destinationAddress'
  >,
  calc: Pick<RideCalculation, 'verdict'>,
  options?: { enabled?: boolean; bypassCooldown?: boolean; nowMs?: number }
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
    const text = buildRideSpeechMessage(offer.fareBRL, calc.verdict, offer.app);
    const utterance = new SpeechSynthesisUtterance(text);
    utterance.lang = 'pt-BR';
    utterance.rate = SOFT_VOICE_RATE;
    utterance.pitch = SOFT_VOICE_PITCH;
    utterance.volume = SOFT_VOICE_VOLUME;

    const chosenVoice = selectSofterPtBrVoice(synth.getVoices());
    if (chosenVoice) {
      utterance.voice = chosenVoice;
    }

    if (!synth.speaking) {
      synth.cancel();
    }
    synth.speak(utterance);
    return true;
  } catch {
    return false;
  }
}
