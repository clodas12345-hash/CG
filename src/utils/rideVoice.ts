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

const FEMALE_VOICE_REGEX =
  /(?<![a-z])(female|feminina|feminino|mulher|woman|francisca|luciana|maria|camila|vitoria|vitória|leticia|letícia|mariana|fernanda|juliana|amanda|bianca|gabriela|thalita|brenda|yara|joana|ines|inês|raquel|catarina|sofia)(?![a-z])|-fs-|#female|[_-]f\d{1,2}(?![a-z0-9])|smt[-_]?f\d*/i;

const MALE_VOICE_REGEX =
  /(?<![a-z])(male|masculina|masculino|homem|man|daniel|antonio|antônio|felipe|carlos|fabio|fábio|marcelo|ricardo|lucas|mateus|rafael|thiago|pedro|bruno|vitor|gabriel|heitor|donato|nicolau|humberto|julio|júlio|tiago|duarte|cristiano|joaquim)(?![a-z])|-ms-|#male|[_-]m\d{1,2}(?![a-z0-9])|smt[-_]?m\d*/i;

const LIKELY_DEFAULT_FEMALE_REGEX =
  /pt-br-x-afs(?:-(?:local|network|phone|embedded))?$|google portugu[eê]s do brasil/i;

function classifyVoiceGender(name: string): 'male' | 'female' | 'unknown' {
  const hasFemale = FEMALE_VOICE_REGEX.test(name);
  const hasMale = MALE_VOICE_REGEX.test(name);
  if (hasMale && !hasFemale) return 'male';
  if (hasFemale && !hasMale) return 'female';
  return 'unknown';
}

function resolveVoicePitch(gender: VoiceGenderPreference, matchedExplicitGender: boolean): number {
  if (gender === 'male') {
    return matchedExplicitGender ? 0.94 : 0.62;
  }
  return matchedExplicitGender ? 1.02 : 1.05;
}

function resolveVoiceRate(gender: VoiceGenderPreference, matchedExplicitGender: boolean): number {
  return gender === 'male' && !matchedExplicitGender ? 0.91 : SOFT_VOICE_RATE;
}

function selectSofterPtBrVoice(
  voices: SpeechSynthesisVoice[],
  gender: VoiceGenderPreference = 'female'
): { voice: SpeechSynthesisVoice | null; matchedExplicitGender: boolean } {
  const ptVoices = voices.filter((v) => v.lang.toLowerCase().startsWith('pt'));
  if (ptVoices.length === 0) return { voice: null, matchedExplicitGender: false };

  const baseScore = (v: SpeechSynthesisVoice): number => {
    let score = 0;
    const langLower = v.lang.toLowerCase();
    const nameLower = v.name.toLowerCase();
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
      score -= 80;
    }
    return score;
  };

  const pickFor = (wantFemale: boolean, avoidVoiceURI?: string) => {
    let best: SpeechSynthesisVoice | null = null;
    let bestScore = -Infinity;
    for (const v of ptVoices) {
      let score = baseScore(v);
      const vGender = classifyVoiceGender(v.name);
      if (wantFemale) {
        if (vGender === 'female') score += 1000;
        else if (vGender === 'male') score -= 1000;
        else if (LIKELY_DEFAULT_FEMALE_REGEX.test(v.name)) score += 120;
      } else {
        if (vGender === 'male') score += 1000;
        else if (vGender === 'female') score -= 1000;
        else if (LIKELY_DEFAULT_FEMALE_REGEX.test(v.name)) score -= 280;
      }
      if (avoidVoiceURI && v.voiceURI === avoidVoiceURI) {
        score -= 400;
      }
      if (score > bestScore) {
        bestScore = score;
        best = v;
      }
    }
    const matched = best ? classifyVoiceGender(best.name) === (wantFemale ? 'female' : 'male') : false;
    return { voice: best, matchedExplicitGender: matched };
  };

  if (gender !== 'male') {
    return pickFor(true);
  }

  const femalePick = pickFor(true);
  const malePick = pickFor(false);
  if (malePick.matchedExplicitGender) {
    return malePick;
  }
  if (ptVoices.length >= 2 && malePick.voice && femalePick.voice && malePick.voice.voiceURI === femalePick.voice.voiceURI) {
    const altPick = pickFor(false, femalePick.voice.voiceURI);
    if (altPick.voice) return altPick;
  }
  return malePick;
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
    utterance.rate = resolveVoiceRate(gender, matchedExplicitGender);
    utterance.pitch = resolveVoicePitch(gender, matchedExplicitGender);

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
    utterance.rate = resolveVoiceRate(gender, matchedExplicitGender);
    utterance.pitch = resolveVoicePitch(gender, matchedExplicitGender);

    // Enfileira logo após a fala do veredito para não cortar o valor da corrida
    synth.speak(utterance);
    return true;
  } catch {
    return false;
  }
}

