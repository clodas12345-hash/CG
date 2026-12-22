import type { HexGridMode, HexTierId } from '../types/ride';

export const SP_CENTER_LAT = -23.5505;
export const SP_CENTER_LNG = -46.6333;

// Hexágono regular de EXATAMENTE 500 m²: A = (3√3 / 2) * s² -> s = sqrt(2*500 / (3√3)) ≈ 13.8726 m
export const HEX_500M2_SIDE_METERS = Math.sqrt((2 * 500) / (3 * Math.sqrt(3)));
export const HEX_500M2_SPACING_METERS = HEX_500M2_SIDE_METERS * Math.sqrt(3);

// Grade de 500 m entre centros (usada no Mapa de Calor e compatível com seleções anteriores)
export const HEX_500M_SPACING_METERS = 500.0;

export interface HexTierDef {
  id: HexTierId;
  spacingMeters: number;
  label: string;
  shortLabel: string;
  kind: 'micro' | 'bairro' | 'macro';
}

// Ordenado do MAIS FINO (micro) para o MAIS AMPLO (macro)
export const HEX_TIERS_FINE_TO_COARSE: HexTierDef[] = [
  {
    id: 'a',
    spacingMeters: HEX_500M2_SPACING_METERS,
    label: '500 m² exato (Rua)',
    shortLabel: '500 m²',
    kind: 'micro',
  },
  {
    id: 'b',
    spacingMeters: 150.0,
    label: '150 m (Quarteirão)',
    shortLabel: '150 m',
    kind: 'micro',
  },
  {
    id: 'z',
    spacingMeters: HEX_500M_SPACING_METERS,
    label: '500 m (Bairro)',
    shortLabel: '500 m',
    kind: 'bairro',
  },
  {
    id: 'c',
    spacingMeters: 1000.0,
    label: '1 km (Setor)',
    shortLabel: '1 km',
    kind: 'bairro',
  },
  {
    id: 'd',
    spacingMeters: 2500.0,
    label: '2,5 km (Região)',
    shortLabel: '2,5 km',
    kind: 'macro',
  },
  {
    id: 'e',
    spacingMeters: 6000.0,
    label: '6 km (Macro / Serra)',
    shortLabel: '6 km',
    kind: 'macro',
  },
];

const TIER_MAP: Record<HexTierId, HexTierDef> = HEX_TIERS_FINE_TO_COARSE.reduce(
  (acc, item) => {
    acc[item.id] = item;
    return acc;
  },
  {} as Record<HexTierId, HexTierDef>
);

export const SP_NEIGHBORHOODS: Array<{ name: string; lat: number; lng: number; zoom?: number }> = [
  { name: 'Centro', lat: -23.5505, lng: -46.6333, zoom: 12 },
  { name: 'Serra Cantareira', lat: -23.4375, lng: -46.6365, zoom: 10 },
  { name: 'Guarulhos', lat: -23.4543, lng: -46.5333, zoom: 10.5 },
  { name: 'Paulista', lat: -23.5614, lng: -46.6559, zoom: 13.5 },
  { name: 'Pinheiros', lat: -23.5673, lng: -46.6939, zoom: 13.5 },
  { name: 'Tatuapé', lat: -23.5401, lng: -46.5766, zoom: 13 },
  { name: 'Penha', lat: -23.5249, lng: -46.5442, zoom: 13 },
  { name: 'Moema', lat: -23.6012, lng: -46.6657, zoom: 13.5 },
  { name: 'Vila Mariana', lat: -23.5892, lng: -46.6347, zoom: 13.5 },
  { name: 'Santana', lat: -23.5028, lng: -46.6258, zoom: 13 },
  { name: 'Barra Funda', lat: -23.5256, lng: -46.6673, zoom: 13 },
  { name: 'Itaquera', lat: -23.5425, lng: -46.4562, zoom: 12.5 },
  { name: 'Morumbi', lat: -23.6001, lng: -46.7165, zoom: 13 },
  { name: 'Congonhas', lat: -23.6261, lng: -46.6564, zoom: 13 },
  { name: 'Mairiporã', lat: -23.3189, lng: -46.5869, zoom: 10 },
];

export type SpZoneCategory =
  | 'Centro'
  | 'Zona Sul'
  | 'Zona Oeste'
  | 'Zona Norte'
  | 'Zona Leste'
  | 'Grande SP';

export interface SpRegionPreset {
  id: string;
  name: string;
  zone: SpZoneCategory;
  lat: number;
  lng: number;
  tier: HexTierId;
  defaultZoom: number;
}

export const SP_ZONE_CATEGORIES: SpZoneCategory[] = [
  'Centro',
  'Zona Sul',
  'Zona Oeste',
  'Zona Norte',
  'Zona Leste',
  'Grande SP',
];

export const SP_REGION_PRESETS: SpRegionPreset[] = [
  // Centro
  { id: 'centro_se', name: 'Centro Histórico / Sé', zone: 'Centro', lat: -23.5505, lng: -46.6333, tier: 'c', defaultZoom: 13.0 },
  { id: 'republica', name: 'República / Sta. Cecília', zone: 'Centro', lat: -23.5431, lng: -46.6433, tier: 'c', defaultZoom: 13.5 },
  { id: 'vila_buarque', name: 'Vila Buarque / Mackenzie', zone: 'Centro', lat: -23.5469, lng: -46.6508, tier: 'c', defaultZoom: 13.5 },
  { id: 'higienopolis', name: 'Higienópolis / Pacaembu', zone: 'Centro', lat: -23.5453, lng: -46.6606, tier: 'c', defaultZoom: 13.5 },
  { id: 'consolacao', name: 'Consolação / Bela Vista', zone: 'Centro', lat: -23.5569, lng: -46.6531, tier: 'c', defaultZoom: 13.5 },
  { id: 'bexiga', name: 'Bexiga / Morro dos Ingleses', zone: 'Centro', lat: -23.5594, lng: -46.6464, tier: 'c', defaultZoom: 13.5 },
  { id: 'paulista', name: 'Av. Paulista / Jardins', zone: 'Centro', lat: -23.5614, lng: -46.6559, tier: 'c', defaultZoom: 13.5 },
  { id: 'liberdade', name: 'Liberdade / Aclimação', zone: 'Centro', lat: -23.5665, lng: -46.6345, tier: 'c', defaultZoom: 13.5 },
  { id: 'glicerio', name: 'Glicério / Lavapés', zone: 'Centro', lat: -23.5586, lng: -46.6257, tier: 'c', defaultZoom: 13.5 },
  { id: 'bras', name: 'Brás / Pari', zone: 'Centro', lat: -23.5427, lng: -46.6152, tier: 'c', defaultZoom: 13.5 },
  { id: 'caninde', name: 'Canindé', zone: 'Centro', lat: -23.5269, lng: -46.6208, tier: 'c', defaultZoom: 13.5 },
  { id: 'bom_retiro', name: 'Bom Retiro / Luz', zone: 'Centro', lat: -23.5284, lng: -46.6368, tier: 'c', defaultZoom: 13.5 },
  { id: 'campos_eliseos', name: 'Campos Elíseos / Sta. Ifigênia', zone: 'Centro', lat: -23.5364, lng: -46.6435, tier: 'c', defaultZoom: 13.5 },
  { id: 'cambuci', name: 'Cambuci', zone: 'Centro', lat: -23.5653, lng: -46.6194, tier: 'c', defaultZoom: 13.5 },
  // Zona Sul
  { id: 'jardim_paulista', name: 'Jardim Paulista / Jd. Europa', zone: 'Zona Sul', lat: -23.5718, lng: -46.6669, tier: 'c', defaultZoom: 13.5 },
  { id: 'ibirapuera', name: 'Parque Ibirapuera / Indianópolis', zone: 'Zona Sul', lat: -23.5882, lng: -46.6579, tier: 'c', defaultZoom: 13.5 },
  { id: 'paraiso', name: 'Paraíso', zone: 'Zona Sul', lat: -23.5754, lng: -46.6416, tier: 'c', defaultZoom: 13.5 },
  { id: 'vila_mariana', name: 'Vila Mariana', zone: 'Zona Sul', lat: -23.5892, lng: -46.6347, tier: 'c', defaultZoom: 13.5 },
  { id: 'chacara_klabin', name: 'Chácara Klabin / Vila Clementino', zone: 'Zona Sul', lat: -23.5931, lng: -46.6285, tier: 'c', defaultZoom: 13.5 },
  { id: 'moema', name: 'Moema', zone: 'Zona Sul', lat: -23.6012, lng: -46.6657, tier: 'c', defaultZoom: 13.5 },
  { id: 'vila_nova_conceicao', name: 'Vila Nova Conceição', zone: 'Zona Sul', lat: -23.5919, lng: -46.6725, tier: 'c', defaultZoom: 13.5 },
  { id: 'itaim_bibi', name: 'Itaim Bibi', zone: 'Zona Sul', lat: -23.5844, lng: -46.6786, tier: 'c', defaultZoom: 13.5 },
  { id: 'vila_olimpia', name: 'Vila Olímpia', zone: 'Zona Sul', lat: -23.5955, lng: -46.6852, tier: 'c', defaultZoom: 13.5 },
  { id: 'brooklin', name: 'Brooklin', zone: 'Zona Sul', lat: -23.6105, lng: -46.6897, tier: 'c', defaultZoom: 13.5 },
  { id: 'campo_belo', name: 'Campo Belo', zone: 'Zona Sul', lat: -23.6213, lng: -46.6697, tier: 'c', defaultZoom: 13.5 },
  { id: 'congonhas', name: 'Aeroporto Congonhas', zone: 'Zona Sul', lat: -23.6261, lng: -46.6564, tier: 'c', defaultZoom: 13.5 },
  { id: 'mirandopolis', name: 'Mirandópolis / Pça. da Árvore', zone: 'Zona Sul', lat: -23.6105, lng: -46.6391, tier: 'c', defaultZoom: 13.5 },
  { id: 'saude', name: 'Saúde / Bosque da Saúde', zone: 'Zona Sul', lat: -23.6184, lng: -46.6335, tier: 'c', defaultZoom: 13.5 },
  { id: 'ipiranga', name: 'Ipiranga', zone: 'Zona Sul', lat: -23.5868, lng: -46.6095, tier: 'c', defaultZoom: 13.5 },
  { id: 'cursino', name: 'Cursino / Saúde Sul', zone: 'Zona Sul', lat: -23.6295, lng: -46.6152, tier: 'c', defaultZoom: 13.0 },
  { id: 'sacoma', name: 'Sacomã / Anchieta', zone: 'Zona Sul', lat: -23.6114, lng: -46.5978, tier: 'c', defaultZoom: 13.0 },
  { id: 'vila_mascote', name: 'Vila Mascote / Sta. Catarina', zone: 'Zona Sul', lat: -23.6435, lng: -46.6584, tier: 'c', defaultZoom: 13.0 },
  { id: 'jabaquara', name: 'Jabaquara / Conceição', zone: 'Zona Sul', lat: -23.6462, lng: -46.6413, tier: 'd', defaultZoom: 12.5 },
  { id: 'cidade_ademar', name: 'Cidade Ademar / Cupecê', zone: 'Zona Sul', lat: -23.6716, lng: -46.6568, tier: 'd', defaultZoom: 12.5 },
  { id: 'pedreira', name: 'Pedreira / Balneário Mar Paulista', zone: 'Zona Sul', lat: -23.6946, lng: -46.6551, tier: 'd', defaultZoom: 12.0 },
  { id: 'morumbi', name: 'Morumbi / Real Parque', zone: 'Zona Sul', lat: -23.6001, lng: -46.7165, tier: 'd', defaultZoom: 12.5 },
  { id: 'vila_andrade', name: 'Vila Andrade / Panamby', zone: 'Zona Sul', lat: -23.6275, lng: -46.7318, tier: 'c', defaultZoom: 13.0 },
  { id: 'santo_amaro', name: 'Santo Amaro / Chác. Sto. Antônio', zone: 'Zona Sul', lat: -23.6487, lng: -46.7062, tier: 'd', defaultZoom: 12.5 },
  { id: 'socorro', name: 'Socorro / Largo Treze', zone: 'Zona Sul', lat: -23.6665, lng: -46.7067, tier: 'c', defaultZoom: 13.0 },
  { id: 'interlagos', name: 'Interlagos / Autódromo', zone: 'Zona Sul', lat: -23.6869, lng: -46.7009, tier: 'd', defaultZoom: 12.5 },
  { id: 'cidade_dutra', name: 'Cidade Dutra', zone: 'Zona Sul', lat: -23.7116, lng: -46.6974, tier: 'd', defaultZoom: 12.0 },
  { id: 'grajau', name: 'Grajaú', zone: 'Zona Sul', lat: -23.7483, lng: -46.6836, tier: 'e', defaultZoom: 11.0 },
  { id: 'parelheiros', name: 'Parelheiros', zone: 'Zona Sul', lat: -23.8273, lng: -46.7279, tier: 'e', defaultZoom: 10.5 },
  { id: 'campo_limpo', name: 'Campo Limpo', zone: 'Zona Sul', lat: -23.6462, lng: -46.7623, tier: 'd', defaultZoom: 12.5 },
  { id: 'capao_redondo', name: 'Capão Redondo', zone: 'Zona Sul', lat: -23.6694, lng: -46.7745, tier: 'd', defaultZoom: 12.0 },
  { id: 'jardim_angela', name: 'Jardim Ângela / M\'Boi Mirim', zone: 'Zona Sul', lat: -23.6941, lng: -46.7712, tier: 'd', defaultZoom: 12.0 },
  // Zona Oeste
  { id: 'pinheiros', name: 'Pinheiros / Faria Lima', zone: 'Zona Oeste', lat: -23.5673, lng: -46.6939, tier: 'c', defaultZoom: 13.5 },
  { id: 'vila_madalena', name: 'Vila Madalena / Sumarezinho', zone: 'Zona Oeste', lat: -23.5533, lng: -46.6915, tier: 'c', defaultZoom: 13.5 },
  { id: 'alto_pinheiros', name: 'Alto de Pinheiros / Villa-Lobos', zone: 'Zona Oeste', lat: -23.5508, lng: -46.7138, tier: 'c', defaultZoom: 13.0 },
  { id: 'perdizes', name: 'Perdizes / Sumaré', zone: 'Zona Oeste', lat: -23.5356, lng: -46.6789, tier: 'c', defaultZoom: 13.5 },
  { id: 'pompeia', name: 'Pompeia / Bourbon', zone: 'Zona Oeste', lat: -23.5295, lng: -46.6845, tier: 'c', defaultZoom: 13.5 },
  { id: 'agua_branca', name: 'Água Branca', zone: 'Zona Oeste', lat: -23.5245, lng: -46.6761, tier: 'c', defaultZoom: 13.5 },
  { id: 'barra_funda', name: 'Barra Funda / Memorial', zone: 'Zona Oeste', lat: -23.5256, lng: -46.6673, tier: 'c', defaultZoom: 13.5 },
  { id: 'lapa', name: 'Lapa / Alto da Lapa', zone: 'Zona Oeste', lat: -23.5218, lng: -46.7024, tier: 'c', defaultZoom: 13.5 },
  { id: 'vila_romana', name: 'Vila Romana / City Lapa', zone: 'Zona Oeste', lat: -23.5318, lng: -46.7056, tier: 'c', defaultZoom: 13.5 },
  { id: 'vila_leopoldina', name: 'Vila Leopoldina', zone: 'Zona Oeste', lat: -23.5269, lng: -46.7312, tier: 'c', defaultZoom: 13.5 },
  { id: 'vila_anastacio', name: 'Vila Anastácio / Anastácio', zone: 'Zona Oeste', lat: -23.5112, lng: -46.7279, tier: 'c', defaultZoom: 13.0 },
  { id: 'butanta', name: 'Butantã / USP', zone: 'Zona Oeste', lat: -23.5718, lng: -46.7192, tier: 'd', defaultZoom: 12.5 },
  { id: 'caxingui', name: 'Caxingui / Previdência', zone: 'Zona Oeste', lat: -23.5784, lng: -46.7224, tier: 'c', defaultZoom: 13.0 },
  { id: 'vila_sonia', name: 'Vila Sônia', zone: 'Zona Oeste', lat: -23.5975, lng: -46.7385, tier: 'c', defaultZoom: 13.0 },
  { id: 'bonfiglioli', name: 'Jardim Bonfiglioli / Rio Pequeno', zone: 'Zona Oeste', lat: -23.5746, lng: -46.7495, tier: 'c', defaultZoom: 13.0 },
  { id: 'raposo_tavares', name: 'Raposo Tavares (Km 14–18)', zone: 'Zona Oeste', lat: -23.5887, lng: -46.7745, tier: 'd', defaultZoom: 12.0 },
  { id: 'jaguare', name: 'Jaguaré', zone: 'Zona Oeste', lat: -23.5453, lng: -46.7469, tier: 'c', defaultZoom: 13.0 },
  { id: 'pirituba', name: 'Pirituba / São Domingos', zone: 'Zona Oeste', lat: -23.4882, lng: -46.7279, tier: 'd', defaultZoom: 12.5 },
  { id: 'jaragua', name: 'Jaraguá / Perus', zone: 'Zona Oeste', lat: -23.4508, lng: -46.7468, tier: 'd', defaultZoom: 12.0 },
  // Zona Norte
  { id: 'serra_cantareira', name: 'Serra da Cantareira (Toda)', zone: 'Zona Norte', lat: -23.4375, lng: -46.6365, tier: 'e', defaultZoom: 10.0 },
  { id: 'santana', name: 'Santana', zone: 'Zona Norte', lat: -23.5028, lng: -46.6258, tier: 'c', defaultZoom: 13.0 },
  { id: 'agua_fria', name: 'Água Fria / Jardim França', zone: 'Zona Norte', lat: -23.4878, lng: -46.6232, tier: 'c', defaultZoom: 13.0 },
  { id: 'parada_inglesa', name: 'Parada Inglesa / Jd. São Paulo', zone: 'Zona Norte', lat: -23.4871, lng: -46.6095, tier: 'c', defaultZoom: 13.0 },
  { id: 'tucuruvi', name: 'Tucuruvi / Vila Mazzei', zone: 'Zona Norte', lat: -23.4796, lng: -46.6031, tier: 'c', defaultZoom: 13.0 },
  { id: 'mandaqui', name: 'Mandaqui / Horto Florestal', zone: 'Zona Norte', lat: -23.4748, lng: -46.6433, tier: 'd', defaultZoom: 12.5 },
  { id: 'lauzane', name: 'Lauzane Paulista', zone: 'Zona Norte', lat: -23.4792, lng: -46.6524, tier: 'c', defaultZoom: 13.0 },
  { id: 'tremembe', name: 'Tremembé / Jaçanã', zone: 'Zona Norte', lat: -23.4577, lng: -46.5975, tier: 'd', defaultZoom: 12.5 },
  { id: 'vila_gustavo', name: 'Vila Gustavo / Vila Medeiros', zone: 'Zona Norte', lat: -23.4856, lng: -46.5887, tier: 'c', defaultZoom: 13.0 },
  { id: 'edu_chaves', name: 'Parque Edu Chaves', zone: 'Zona Norte', lat: -23.4922, lng: -46.5724, tier: 'c', defaultZoom: 13.0 },
  { id: 'imirim', name: 'Imirim / Parque Peruche', zone: 'Zona Norte', lat: -23.4953, lng: -46.6468, tier: 'c', defaultZoom: 13.0 },
  { id: 'casa_verde', name: 'Casa Verde', zone: 'Zona Norte', lat: -23.5078, lng: -46.6556, tier: 'c', defaultZoom: 13.0 },
  { id: 'limao', name: 'Limão', zone: 'Zona Norte', lat: -23.5042, lng: -46.6736, tier: 'c', defaultZoom: 13.0 },
  { id: 'freguesia_o', name: 'Freguesia do Ó', zone: 'Zona Norte', lat: -23.4959, lng: -46.6967, tier: 'c', defaultZoom: 13.0 },
  { id: 'cachoeirinha', name: 'Cachoeirinha / Vila Nova', zone: 'Zona Norte', lat: -23.4694, lng: -46.6689, tier: 'c', defaultZoom: 13.0 },
  { id: 'brasilandia', name: 'Brasilândia', zone: 'Zona Norte', lat: -23.4614, lng: -46.6916, tier: 'd', defaultZoom: 12.5 },
  { id: 'vila_guilherme', name: 'Vila Guilherme', zone: 'Zona Norte', lat: -23.5131, lng: -46.6079, tier: 'c', defaultZoom: 13.0 },
  { id: 'vila_maria', name: 'Vila Maria', zone: 'Zona Norte', lat: -23.5122, lng: -46.5889, tier: 'c', defaultZoom: 13.0 },
  { id: 'tiete_anhembi', name: 'Rod. Tietê / Anhembi / Expo Center Norte', zone: 'Zona Norte', lat: -23.5159, lng: -46.6247, tier: 'c', defaultZoom: 13.5 },
  // Zona Leste
  { id: 'mooca', name: 'Mooca / Parque da Mooca', zone: 'Zona Leste', lat: -23.5553, lng: -46.5961, tier: 'c', defaultZoom: 13.5 },
  { id: 'belem_bresser', name: 'Belém / Bresser', zone: 'Zona Leste', lat: -23.5419, lng: -46.5939, tier: 'c', defaultZoom: 13.5 },
  { id: 'agua_rasa', name: 'Água Rasa', zone: 'Zona Leste', lat: -23.5646, lng: -46.5786, tier: 'c', defaultZoom: 13.0 },
  { id: 'tatuape', name: 'Tatuapé', zone: 'Zona Leste', lat: -23.5401, lng: -46.5766, tier: 'c', defaultZoom: 13.0 },
  { id: 'carrao', name: 'Carrão / Vila Carrão', zone: 'Zona Leste', lat: -23.5446, lng: -46.5442, tier: 'c', defaultZoom: 13.0 },
  { id: 'analia_franco', name: 'Anália Franco', zone: 'Zona Leste', lat: -23.5597, lng: -46.5644, tier: 'c', defaultZoom: 13.0 },
  { id: 'vila_formosa', name: 'Vila Formosa', zone: 'Zona Leste', lat: -23.5681, lng: -46.5484, tier: 'c', defaultZoom: 13.0 },
  { id: 'vila_prudente', name: 'Vila Prudente / Alpina', zone: 'Zona Leste', lat: -23.5835, lng: -46.5819, tier: 'c', defaultZoom: 13.0 },
  { id: 'sao_lucas', name: 'Parque São Lucas / Vila Ema', zone: 'Zona Leste', lat: -23.5912, lng: -46.5508, tier: 'c', defaultZoom: 13.0 },
  { id: 'sapopemba', name: 'Sapopemba', zone: 'Zona Leste', lat: -23.6032, lng: -46.5122, tier: 'd', defaultZoom: 12.5 },
  { id: 'penha', name: 'Penha / Cangaíba', zone: 'Zona Leste', lat: -23.5249, lng: -46.5442, tier: 'c', defaultZoom: 13.0 },
  { id: 'vila_matilde', name: 'Vila Matilde / Patriarca', zone: 'Zona Leste', lat: -23.5336, lng: -46.5245, tier: 'c', defaultZoom: 13.0 },
  { id: 'guilhermina', name: 'Guilhermina-Esperança / Vila Ré', zone: 'Zona Leste', lat: -23.5292, lng: -46.5082, tier: 'c', defaultZoom: 13.0 },
  { id: 'artur_alvim', name: 'Artur Alvim', zone: 'Zona Leste', lat: -23.5396, lng: -46.4852, tier: 'c', defaultZoom: 13.0 },
  { id: 'aricanduva', name: 'Aricanduva', zone: 'Zona Leste', lat: -23.5665, lng: -46.5142, tier: 'd', defaultZoom: 12.5 },
  { id: 'itaquera', name: 'Itaquera / Arena Corinthians', zone: 'Zona Leste', lat: -23.5425, lng: -46.4562, tier: 'd', defaultZoom: 12.5 },
  { id: 'parque_carmo', name: 'Parque do Carmo / Cidade Líder', zone: 'Zona Leste', lat: -23.5734, lng: -46.4848, tier: 'd', defaultZoom: 12.5 },
  { id: 'ermelino', name: 'Ermelino Matarazzo / Ponte Rasa', zone: 'Zona Leste', lat: -23.4956, lng: -46.4892, tier: 'c', defaultZoom: 13.0 },
  { id: 'sao_miguel', name: 'São Miguel Paulista', zone: 'Zona Leste', lat: -23.4926, lng: -46.4408, tier: 'd', defaultZoom: 12.0 },
  { id: 'itaim_paulista', name: 'Itaim Paulista', zone: 'Zona Leste', lat: -23.5015, lng: -46.4018, tier: 'd', defaultZoom: 12.0 },
  { id: 'guaianases', name: 'Guaianases', zone: 'Zona Leste', lat: -23.5424, lng: -46.4152, tier: 'd', defaultZoom: 12.0 },
  { id: 'sao_mateus', name: 'São Mateus', zone: 'Zona Leste', lat: -23.6096, lng: -46.4731, tier: 'd', defaultZoom: 12.0 },
  { id: 'cidade_tiradentes', name: 'Cidade Tiradentes', zone: 'Zona Leste', lat: -23.5882, lng: -46.4036, tier: 'd', defaultZoom: 12.0 },
  // Grande SP
  { id: 'gru_aeroporto', name: 'Aeroporto de Guarulhos (GRU)', zone: 'Grande SP', lat: -23.4356, lng: -46.4731, tier: 'd', defaultZoom: 12.0 },
  { id: 'guarulhos_centro', name: 'Guarulhos (Centro)', zone: 'Grande SP', lat: -23.4543, lng: -46.5333, tier: 'e', defaultZoom: 10.5 },
  { id: 'guarulhos_vila_galvao', name: 'Guarulhos (Vila Galvão / Maia)', zone: 'Grande SP', lat: -23.4568, lng: -46.5542, tier: 'd', defaultZoom: 12.0 },
  { id: 'guarulhos_bonsucesso', name: 'Guarulhos (Bonsucesso / Pimentas)', zone: 'Grande SP', lat: -23.4184, lng: -46.4012, tier: 'e', defaultZoom: 11.0 },
  { id: 'mairipora', name: 'Mairiporã', zone: 'Grande SP', lat: -23.3189, lng: -46.5869, tier: 'e', defaultZoom: 10.0 },
  { id: 'caieiras', name: 'Caieiras', zone: 'Grande SP', lat: -23.3645, lng: -46.7408, tier: 'e', defaultZoom: 11.0 },
  { id: 'franco_rocha', name: 'Franco da Rocha', zone: 'Grande SP', lat: -23.3282, lng: -46.7274, tier: 'e', defaultZoom: 11.0 },
  { id: 'aruja', name: 'Arujá', zone: 'Grande SP', lat: -23.3965, lng: -46.3214, tier: 'e', defaultZoom: 11.0 },
  { id: 'itaquaquecetuba', name: 'Itaquaquecetuba', zone: 'Grande SP', lat: -23.4862, lng: -46.3484, tier: 'e', defaultZoom: 11.0 },
  { id: 'poa_ferraz', name: 'Poá / Ferraz de Vasconcelos', zone: 'Grande SP', lat: -23.5326, lng: -46.3532, tier: 'd', defaultZoom: 11.5 },
  { id: 'suzano', name: 'Suzano', zone: 'Grande SP', lat: -23.5425, lng: -46.3108, tier: 'e', defaultZoom: 11.0 },
  { id: 'mogi_cruzes', name: 'Mogi das Cruzes', zone: 'Grande SP', lat: -23.5228, lng: -46.1883, tier: 'e', defaultZoom: 10.5 },
  { id: 'osasco', name: 'Osasco', zone: 'Grande SP', lat: -23.5325, lng: -46.7917, tier: 'e', defaultZoom: 11.0 },
  { id: 'carapicuiba', name: 'Carapicuíba', zone: 'Grande SP', lat: -23.5228, lng: -46.8358, tier: 'd', defaultZoom: 12.0 },
  { id: 'barueri_alphaville', name: 'Barueri / Alphaville', zone: 'Grande SP', lat: -23.4995, lng: -46.8511, tier: 'e', defaultZoom: 10.5 },
  { id: 'santana_parnaiba', name: 'Santana de Parnaíba', zone: 'Grande SP', lat: -23.4439, lng: -46.9178, tier: 'e', defaultZoom: 10.5 },
  { id: 'cotia_granja', name: 'Cotia / Granja Viana', zone: 'Grande SP', lat: -23.6022, lng: -46.9194, tier: 'e', defaultZoom: 10.5 },
  { id: 'taboao_serra', name: 'Taboão da Serra', zone: 'Grande SP', lat: -23.6089, lng: -46.7575, tier: 'd', defaultZoom: 12.0 },
  { id: 'embu_artes', name: 'Embu das Artes', zone: 'Grande SP', lat: -23.6489, lng: -46.8522, tier: 'e', defaultZoom: 11.0 },
  { id: 'itapecerica', name: 'Itapecerica da Serra', zone: 'Grande SP', lat: -23.7172, lng: -46.8492, tier: 'e', defaultZoom: 11.0 },
  { id: 'sao_caetano', name: 'São Caetano do Sul', zone: 'Grande SP', lat: -23.6229, lng: -46.5548, tier: 'd', defaultZoom: 12.0 },
  { id: 'santo_andre', name: 'Santo André', zone: 'Grande SP', lat: -23.6639, lng: -46.5383, tier: 'e', defaultZoom: 11.0 },
  { id: 'sao_bernardo', name: 'São Bernardo do Campo', zone: 'Grande SP', lat: -23.6914, lng: -46.5646, tier: 'e', defaultZoom: 11.0 },
  { id: 'diadema', name: 'Diadema', zone: 'Grande SP', lat: -23.6865, lng: -46.6205, tier: 'd', defaultZoom: 12.0 },
  { id: 'maua', name: 'Mauá', zone: 'Grande SP', lat: -23.6678, lng: -46.4614, tier: 'e', defaultZoom: 11.0 },
];

export function isValidHexTier(value: string): value is HexTierId {
  return value in TIER_MAP;
}

export function getTierDef(tier: HexTierId): HexTierDef {
  return TIER_MAP[tier];
}

export function tierIndexFineToCoarse(tier: HexTierId): number {
  return HEX_TIERS_FINE_TO_COARSE.findIndex((t) => t.id === tier);
}

/**
 * Escolhe o tamanho ideal do hexágono conforme o zoom:
 * Zoom afastado -> Macro (6 km / 2,5 km) para selecionar uma região inteira como a Serra de uma só vez.
 * Zoom aproximado -> Micro (150 m / 500 m² exato) para precisão rua a rua.
 */
export function resolveTierForZoom(zoom: number): HexTierId {
  if (zoom < 10.3) return 'e';
  if (zoom < 11.7) return 'd';
  if (zoom < 13.0) return 'c';
  if (zoom < 14.3) return 'z';
  if (zoom < 16.2) return 'b';
  return 'a';
}

export function resolveActiveTier(mode: HexGridMode, zoom: number): HexTierId {
  return mode === 'auto' ? resolveTierForZoom(zoom) : mode;
}

export function minZoomForTier(tier: HexTierId): number {
  switch (tier) {
    case 'e':
      return 8.5;
    case 'd':
      return 9.5;
    case 'c':
      return 11.0;
    case 'z':
      return 12.2;
    case 'b':
      return 13.6;
    case 'a':
      return 15.8;
  }
}

export function idealZoomForTier(tier: HexTierId): number {
  switch (tier) {
    case 'e':
      return 9.8;
    case 'd':
      return 11.0;
    case 'c':
      return 12.3;
    case 'z':
      return 13.6;
    case 'b':
      return 15.0;
    case 'a':
      return 17.2;
  }
}

export function spacingForMode(mode: HexTierId): number {
  return TIER_MAP[mode].spacingMeters;
}

export function latLngToAxial(
  lat: number,
  lng: number,
  tier: HexTierId
): { q: number; r: number } {
  const spacing = spacingForMode(tier);
  const metersPerDegLat = 111320.0;
  const metersPerDegLng =
    111320.0 * Math.max(0.1, Math.cos((SP_CENTER_LAT * Math.PI) / 180));
  const x = (lng - SP_CENTER_LNG) * metersPerDegLng;
  const y = (lat - SP_CENTER_LAT) * metersPerDegLat;
  const size = spacing / Math.sqrt(3);

  const fracQ = ((Math.sqrt(3) / 3) * x - (1 / 3) * y) / size;
  const fracR = ((2 / 3) * y) / size;
  const fracS = -fracQ - fracR;

  let q = Math.round(fracQ);
  let r = Math.round(fracR);
  const s = Math.round(fracS);

  const qDiff = Math.abs(q - fracQ);
  const rDiff = Math.abs(r - fracR);
  const sDiff = Math.abs(s - fracS);

  if (qDiff > rDiff && qDiff > sDiff) {
    q = -r - s;
  } else if (rDiff > sDiff) {
    r = -q - s;
  }

  return { q, r };
}

export function axialToLatLng(
  q: number,
  r: number,
  tier: HexTierId
): [number, number] {
  const spacing = spacingForMode(tier);
  const metersPerDegLat = 111320.0;
  const metersPerDegLng =
    111320.0 * Math.max(0.1, Math.cos((SP_CENTER_LAT * Math.PI) / 180));
  const size = spacing / Math.sqrt(3);
  const x = size * (Math.sqrt(3) * q + (Math.sqrt(3) / 2) * r);
  const y = size * (1.5 * r);
  return [SP_CENTER_LAT + y / metersPerDegLat, SP_CENTER_LNG + x / metersPerDegLng];
}

export function makeHexKey(tier: HexTierId, q: number, r: number): string {
  return `${tier}:${q}:${r}`;
}

export function makeExclusionKey(key: string): string {
  return key.startsWith('!') ? key : `!${key}`;
}

export function parseHexKey(
  rawKey: string
): { tier: HexTierId; q: number; r: number; excluded: boolean; baseKey: string } | null {
  const excluded = rawKey.startsWith('!');
  const baseKey = excluded ? rawKey.slice(1) : rawKey;
  const parts = baseKey.split(':');
  if (parts.length !== 3) return null;
  if (!isValidHexTier(parts[0])) return null;
  const q = Number(parts[1]);
  const r = Number(parts[2]);
  if (!Number.isInteger(q) || !Number.isInteger(r)) return null;
  return { tier: parts[0], q, r, excluded, baseKey };
}

export function buildHexVertices(
  centerLat: number,
  centerLng: number,
  tier: HexTierId
): Array<[number, number]> {
  const spacing = spacingForMode(tier);
  const metersPerDegLat = 111320.0;
  const metersPerDegLng =
    111320.0 * Math.max(0.1, Math.cos((centerLat * Math.PI) / 180));
  const radius = (spacing / Math.sqrt(3)) * 0.985;
  const pts: Array<[number, number]> = [];
  for (let i = 0; i < 6; i++) {
    const angle = ((60 * i - 30) * Math.PI) / 180;
    const dx = radius * Math.cos(angle);
    const dy = radius * Math.sin(angle);
    pts.push([centerLat + dy / metersPerDegLat, centerLng + dx / metersPerDegLng]);
  }
  return pts;
}

export function getBrushHexKeys(
  tier: HexTierId,
  centerQ: number,
  centerR: number,
  ringRadius: number
): string[] {
  const out: string[] = [];
  for (let dq = -ringRadius; dq <= ringRadius; dq++) {
    const rMin = Math.max(-ringRadius, -dq - ringRadius);
    const rMax = Math.min(ringRadius, -dq + ringRadius);
    for (let dr = rMin; dr <= rMax; dr++) {
      out.push(makeHexKey(tier, centerQ + dq, centerR + dr));
    }
  }
  return out;
}

/**
 * Avalia do nível MAIS FINO (micro 500 m²) até o MAIS AMPLO (macro 6 km):
 * o primeiro match define se o ponto está dentro (chave positiva) ou recortado fora (!chave).
 */
export function isPointInPreferredHexes(
  lat: number,
  lng: number,
  preferredKeys: Set<string>,
  skipTierOrFiner?: HexTierId
): boolean {
  if (preferredKeys.size === 0) return false;
  const startIdx = skipTierOrFiner ? tierIndexFineToCoarse(skipTierOrFiner) + 1 : 0;
  for (let i = startIdx; i < HEX_TIERS_FINE_TO_COARSE.length; i++) {
    const tier = HEX_TIERS_FINE_TO_COARSE[i].id;
    const { q, r } = latLngToAxial(lat, lng, tier);
    const base = makeHexKey(tier, q, r);
    if (preferredKeys.has(base) || preferredKeys.has(`!${base}`)) return true;
  }
  return false;
}

const HEX_AXIAL_DIRS: ReadonlyArray<[number, number]> = [
  [1, 0],
  [1, -1],
  [0, -1],
  [-1, 0],
  [-1, 1],
  [0, 1],
];

function hexAxialDistance(q1: number, r1: number, q2: number, r2: number): number {
  const dq = q1 - q2;
  const dr = r1 - r2;
  return (Math.abs(dq) + Math.abs(dq + dr) + Math.abs(dr)) / 2;
}

function maxBridgeStepsForTier(tier: HexTierId): number {
  switch (tier) {
    case 'a':
      return 10;
    case 'b':
      return 8;
    case 'z':
      return 6;
    case 'c':
      return 5;
    case 'd':
      return 4;
    case 'e':
      return 3;
  }
}

function isCoveredByCoarserGreen(
  q: number,
  r: number,
  tier: HexTierId,
  keySet: Set<string>
): boolean {
  const idx = tierIndexFineToCoarse(tier);
  if (idx < 0 || idx >= HEX_TIERS_FINE_TO_COARSE.length - 1) return false;
  const [lat, lng] = axialToLatLng(q, r, tier);
  for (let i = idx + 1; i < HEX_TIERS_FINE_TO_COARSE.length; i++) {
    const ct = HEX_TIERS_FINE_TO_COARSE[i].id;
    const { q: cq, r: cr } = latLngToAxial(lat, lng, ct);
    if (keySet.has(makeHexKey(ct, cq, cr))) return true;
  }
  return false;
}

function buildHexComponents(cells: Map<string, [number, number]>): Array<Array<[number, number]>> {
  const visited = new Set<string>();
  const comps: Array<Array<[number, number]>> = [];
  for (const [k, start] of cells.entries()) {
    if (visited.has(k)) continue;
    visited.add(k);
    const comp: Array<[number, number]> = [];
    const queue: Array<[number, number]> = [start];
    let head = 0;
    while (head < queue.length) {
      const cur = queue[head++];
      comp.push(cur);
      for (const [dq, dr] of HEX_AXIAL_DIRS) {
        const nq = cur[0] + dq;
        const nr = cur[1] + dr;
        const nk = `${nq},${nr}`;
        if (cells.has(nk) && !visited.has(nk)) {
          visited.add(nk);
          queue.push([nq, nr]);
        }
      }
    }
    comps.push(comp);
  }
  return comps;
}

/**
 * 1) Ativa todos os pontos vermelhos (!tier:q:r) como área verde ativa.
 * 2) Junta hexágonos não colados (na mesma escala ou encostando na área macro próxima)
 *    e fecha lacunas cercadas por verde.
 */
export function healAndJoinPreferredHexKeys(
  rawKeys: string[],
  maxTotalKeys = 4000
): string[] {
  const keySet = new Set<string>();
  for (const rk of rawKeys) {
    const parsed = parseHexKey(rk);
    if (!parsed) continue;
    keySet.add(makeHexKey(parsed.tier, parsed.q, parsed.r));
  }
  if (keySet.size === 0) return [];

  for (let tIdx = HEX_TIERS_FINE_TO_COARSE.length - 1; tIdx >= 0; tIdx--) {
    if (keySet.size >= maxTotalKeys) break;
    const tier = HEX_TIERS_FINE_TO_COARSE[tIdx].id;
    const cells = new Map<string, [number, number]>();
    for (const k of keySet) {
      const p = parseHexKey(k);
      if (p && p.tier === tier) {
        cells.set(`${p.q},${p.r}`, [p.q, p.r]);
      }
    }
    if (cells.size === 0) continue;

    // A) Juntar componentes separados na mesma escala dentro do alcance local
    const maxBridge = maxBridgeStepsForTier(tier);
    let comps = buildHexComponents(cells);
    while (comps.length > 1 && keySet.size < maxTotalKeys) {
      let bestA: [number, number] | null = null;
      let bestB: [number, number] | null = null;
      let bestDist = maxBridge + 1;
      for (let i = 0; i < comps.length; i++) {
        const c1 = comps[i];
        for (let j = i + 1; j < comps.length; j++) {
          const c2 = comps[j];
          for (const a of c1) {
            for (const b of c2) {
              const d = hexAxialDistance(a[0], a[1], b[0], b[1]);
              if (d < bestDist) {
                bestDist = d;
                bestA = a;
                bestB = b;
                if (d <= 2) break;
              }
            }
            if (bestDist <= 2) break;
          }
        }
      }
      if (!bestA || !bestB || bestDist <= 1) break;
      const [aq, ar] = bestA;
      const [bq, br] = bestB;
      const aS = -aq - ar;
      const bS = -bq - br;
      for (let step = 1; step < bestDist; step++) {
        const frac = step / bestDist;
        const fq = aq + (bq - aq) * frac + 1e-6;
        const fr = ar + (br - ar) * frac + 1e-6;
        const fs = aS + (bS - aS) * frac - 2e-6;
        let rq = Math.round(fq);
        let rr = Math.round(fr);
        const rs = Math.round(fs);
        const qd = Math.abs(rq - fq);
        const rd = Math.abs(rr - fr);
        const sd = Math.abs(rs - fs);
        if (qd > rd && qd > sd) {
          rq = -rr - rs;
        } else if (rd > sd) {
          rr = -rq - rs;
        }
        const cellKey = `${rq},${rr}`;
        if (!cells.has(cellKey)) {
          cells.set(cellKey, [rq, rr]);
          if (!isCoveredByCoarserGreen(rq, rr, tier, keySet) && keySet.size < maxTotalKeys) {
            keySet.add(makeHexKey(tier, rq, rr));
          }
        }
      }
      comps = buildHexComponents(cells);
    }

    // B) Colar grupos finos até a borda da área macro próxima (até 4 hexágonos)
    if (tIdx < HEX_TIERS_FINE_TO_COARSE.length - 1) {
      for (const comp of buildHexComponents(cells)) {
        if (keySet.size >= maxTotalKeys) break;
        const alreadyTouchesCoarser = comp.some(
          ([cq, cr]) =>
            isCoveredByCoarserGreen(cq, cr, tier, keySet) ||
            HEX_AXIAL_DIRS.some(([dq, dr]) =>
              isCoveredByCoarserGreen(cq + dq, cr + dr, tier, keySet)
            )
        );
        if (alreadyTouchesCoarser) continue;

        const parent = new Map<string, [number, number] | null>();
        const distMap = new Map<string, number>();
        const queue: Array<[number, number]> = [];
        for (const c of comp) {
          const ck = `${c[0]},${c[1]}`;
          parent.set(ck, null);
          distMap.set(ck, 0);
          queue.push(c);
        }
        let bridgeEnd: [number, number] | null = null;
        let head = 0;
        while (head < queue.length && !bridgeEnd) {
          const cur = queue[head++];
          const dist = distMap.get(`${cur[0]},${cur[1]}`) ?? 0;
          if (dist >= 4) continue;
          for (const [dq, dr] of HEX_AXIAL_DIRS) {
            const nq = cur[0] + dq;
            const nr = cur[1] + dr;
            const nk = `${nq},${nr}`;
            if (parent.has(nk)) continue;
            parent.set(nk, cur);
            distMap.set(nk, dist + 1);
            if (isCoveredByCoarserGreen(nq, nr, tier, keySet)) {
              bridgeEnd = cur;
              break;
            }
            queue.push([nq, nr]);
          }
        }
        let walk = bridgeEnd;
        while (walk) {
          const wk = `${walk[0]},${walk[1]}`;
          if (cells.has(wk)) break;
          cells.set(wk, walk);
          if (keySet.size < maxTotalKeys) {
            keySet.add(makeHexKey(tier, walk[0], walk[1]));
          }
          walk = parent.get(wk) ?? null;
        }
      }
    }

    // C) Preencher lacunas cercadas por >= 4 vizinhos verdes
    for (let pass = 0; pass < 2; pass++) {
      if (keySet.size >= maxTotalKeys) break;
      const candidates = new Map<string, [number, number]>();
      for (const [cq, cr] of cells.values()) {
        for (const [dq, dr] of HEX_AXIAL_DIRS) {
          const nq = cq + dq;
          const nr = cr + dr;
          const nk = `${nq},${nr}`;
          if (!cells.has(nk) && !isCoveredByCoarserGreen(nq, nr, tier, keySet)) {
            candidates.set(nk, [nq, nr]);
          }
        }
      }
      let added = false;
      for (const [ck, [cq, cr]] of candidates.entries()) {
        let greenNeighbors = 0;
        for (const [dq, dr] of HEX_AXIAL_DIRS) {
          const nq = cq + dq;
          const nr = cr + dr;
          if (
            cells.has(`${nq},${nr}`) ||
            isCoveredByCoarserGreen(nq, nr, tier, keySet)
          ) {
            greenNeighbors++;
          }
        }
        if (greenNeighbors >= 4) {
          cells.set(ck, [cq, cr]);
          if (keySet.size < maxTotalKeys) {
            keySet.add(makeHexKey(tier, cq, cr));
          }
          added = true;
        }
      }
      if (!added) break;
    }
  }

  return Array.from(keySet);
}

export function sanitizePreferredHexKeys(rawKeys: string[]): string[] {
  if (rawKeys.length === 0) return [];
  if (rawKeys.some((k) => k.startsWith('!'))) {
    return healAndJoinPreferredHexKeys(rawKeys);
  }
  const clean = new Set<string>();
  for (const rk of rawKeys) {
    const parsed = parseHexKey(rk);
    if (parsed) clean.add(makeHexKey(parsed.tier, parsed.q, parsed.r));
  }
  return Array.from(clean);
}

/**
 * Desmarca um hexágono limpo sem criar recortes vermelhos:
 * se estiver coberto por um hexágono macro maior, subdivide as camadas que contêm o ponto
 * preservando o entorno verde e deixando somente a região clicada em branco.
 */
export function unmarkHexCleanly(
  keySet: Set<string>,
  tier: HexTierId,
  q: number,
  r: number,
  maxTotalKeys = 4000
): void {
  const myIdx = tierIndexFineToCoarse(tier);
  if (myIdx < 0) return;
  const [tLat, tLng] = axialToLatLng(q, r, tier);

  for (let i = HEX_TIERS_FINE_TO_COARSE.length - 1; i > myIdx; i--) {
    const ct = HEX_TIERS_FINE_TO_COARSE[i].id;
    const ctSpacing = spacingForMode(ct);
    const { q: cq, r: cr } = latLngToAxial(tLat, tLng, ct);
    const coarseKey = makeHexKey(ct, cq, cr);
    if (!keySet.has(coarseKey)) continue;
    keySet.delete(coarseKey);

    const subTier = HEX_TIERS_FINE_TO_COARSE[i - 1].id;
    const subSpacing = spacingForMode(subTier);
    const { q: centerSubQ, r: centerSubR } = latLngToAxial(tLat, tLng, subTier);
    const rad = Math.ceil(ctSpacing / subSpacing) + 2;
    for (let dq = -rad; dq <= rad; dq++) {
      for (let dr = -rad; dr <= rad; dr++) {
        const sq = centerSubQ + dq;
        const sr = centerSubR + dr;
        const [sLat, sLng] = axialToLatLng(sq, sr, subTier);
        const owner = latLngToAxial(sLat, sLng, ct);
        if (owner.q === cq && owner.r === cr && keySet.size < maxTotalKeys) {
          keySet.add(makeHexKey(subTier, sq, sr));
        }
      }
    }
  }

  keySet.delete(makeHexKey(tier, q, r));
  if (myIdx > 0) {
    for (const existing of Array.from(keySet)) {
      const ep = parseHexKey(existing);
      if (!ep) continue;
      if (tierIndexFineToCoarse(ep.tier) < myIdx) {
        const [eLat, eLng] = axialToLatLng(ep.q, ep.r, ep.tier);
        const owner = latLngToAxial(eLat, eLng, tier);
        if (owner.q === q && owner.r === r) {
          keySet.delete(existing);
        }
      }
    }
  }
}

/**
 * Aplica pintura (+ Marcar -> ativa verde e junta áreas, ou desmarca ao clicar de novo em 1 hex já verde)
 * ou remoção (- Remover) sem gerar recortes vermelhos.
 */
export function applyBrushToPreferredKeys(
  currentKeys: string[],
  tier: HexTierId,
  centerQ: number,
  centerR: number,
  brushRadius: number,
  paintMode: 'add' | 'remove',
  maxTotalKeys = 4000
): string[] {
  const nextSet = new Set<string>();
  for (const rk of currentKeys) {
    const parsed = parseHexKey(rk);
    if (parsed) nextSet.add(makeHexKey(parsed.tier, parsed.q, parsed.r));
  }

  const affected = getBrushHexKeys(tier, centerQ, centerR, brushRadius);

  if (paintMode === 'add') {
    if (brushRadius === 0) {
      const targetKey = makeHexKey(tier, centerQ, centerR);
      const alreadyActive =
        nextSet.has(targetKey) || isCoveredByCoarserGreen(centerQ, centerR, tier, nextSet);
      if (alreadyActive) {
        unmarkHexCleanly(nextSet, tier, centerQ, centerR, maxTotalKeys);
        return Array.from(nextSet);
      }
    }

    for (const key of affected) {
      const parsed = parseHexKey(key);
      if (!parsed) continue;
      const [hcLat, hcLng] = axialToLatLng(parsed.q, parsed.r, tier);
      if (!isPointInPreferredHexes(hcLat, hcLng, nextSet, tier)) {
        if (nextSet.size < maxTotalKeys) nextSet.add(key);
      }
    }
    return healAndJoinPreferredHexKeys(Array.from(nextSet), maxTotalKeys);
  } else {
    for (const key of affected) {
      const parsed = parseHexKey(key);
      if (!parsed) continue;
      unmarkHexCleanly(nextSet, parsed.tier, parsed.q, parsed.r, maxTotalKeys);
    }
    return Array.from(nextSet);
  }
}

function isPointInPolygonLatLng(
  lat: number,
  lng: number,
  polygon: Array<[number, number]>
): boolean {
  if (polygon.length < 3) return false;
  let inside = false;
  for (let i = 0, j = polygon.length - 1; i < polygon.length; j = i++) {
    const [yi, xi] = polygon[i];
    const [yj, xj] = polygon[j];
    const denom = Math.abs(yj - yi) < 1e-12 ? 1e-12 : yj - yi;
    const intersects =
      yi > lat !== yj > lat && lng < ((xj - xi) * (lat - yi)) / denom + xi;
    if (intersects) inside = !inside;
  }
  return inside;
}

export function fillPolygonPreferredHexKeys(
  currentKeys: string[],
  requestedTier: HexTierId,
  polygon: Array<[number, number]>,
  maxTotalKeys = 4000
): string[] {
  const nextSet = new Set(sanitizePreferredHexKeys(currentKeys));
  if (polygon.length < 3) return Array.from(nextSet);

  let minLat = polygon[0][0];
  let maxLat = polygon[0][0];
  let minLng = polygon[0][1];
  let maxLng = polygon[0][1];
  for (const [lat, lng] of polygon) {
    if (lat < minLat) minLat = lat;
    if (lat > maxLat) maxLat = lat;
    if (lng < minLng) minLng = lng;
    if (lng > maxLng) maxLng = lng;
  }

  let effectiveTier: HexTierId = requestedTier;
  const startIdx = Math.max(0, tierIndexFineToCoarse(requestedTier));
  let spacing = spacingForMode(effectiveTier);
  let minQ = 0;
  let maxQ = 0;
  let minR = 0;
  let maxR = 0;

  for (let tIdx = startIdx; tIdx < HEX_TIERS_FINE_TO_COARSE.length; tIdx++) {
    effectiveTier = HEX_TIERS_FINE_TO_COARSE[tIdx].id;
    spacing = spacingForMode(effectiveTier);
    const nw = latLngToAxial(maxLat, minLng, effectiveTier);
    const se = latLngToAxial(minLat, maxLng, effectiveTier);
    const ne = latLngToAxial(maxLat, maxLng, effectiveTier);
    const sw = latLngToAxial(minLat, minLng, effectiveTier);
    minQ = Math.min(nw.q, se.q, ne.q, sw.q) - 1;
    maxQ = Math.max(nw.q, se.q, ne.q, sw.q) + 1;
    minR = Math.min(nw.r, se.r, ne.r, sw.r) - 1;
    maxR = Math.max(nw.r, se.r, ne.r, sw.r) + 1;
    const count = (maxQ - minQ + 1) * (maxR - minR + 1);
    if (count <= 2600 || tIdx === HEX_TIERS_FINE_TO_COARSE.length - 1) {
      break;
    }
  }

  const polyCells = new Map<string, [number, number]>();
  const metersPerDegLat = 111320.0;
  const metersPerDegLng =
    111320.0 * Math.max(0.1, Math.cos((SP_CENTER_LAT * Math.PI) / 180));

  for (let i = 0; i < polygon.length; i++) {
    const a = polygon[i];
    const b = polygon[(i + 1) % polygon.length];
    const dy = (b[0] - a[0]) * metersPerDegLat;
    const dx = (b[1] - a[1]) * metersPerDegLng;
    const distMeters = Math.hypot(dx, dy);
    const steps = Math.max(1, Math.min(320, Math.ceil(distMeters / (spacing * 0.35))));
    for (let s = 0; s <= steps; s++) {
      const t = s / steps;
      const pLat = a[0] + (b[0] - a[0]) * t;
      const pLng = a[1] + (b[1] - a[1]) * t;
      const { q, r } = latLngToAxial(pLat, pLng, effectiveTier);
      polyCells.set(`${q},${r}`, [q, r]);
    }
  }

  const padLat = (spacing * 0.6) / metersPerDegLat;
  const padLng = (spacing * 0.6) / metersPerDegLng;
  let checked = 0;
  for (let r = minR; r <= maxR && checked < 3600; r++) {
    for (let q = minQ; q <= maxQ && checked < 3600; q++) {
      checked++;
      const cellKey = `${q},${r}`;
      if (polyCells.has(cellKey)) continue;
      const [cLat, cLng] = axialToLatLng(q, r, effectiveTier);
      if (
        cLat < minLat - padLat ||
        cLat > maxLat + padLat ||
        cLng < minLng - padLng ||
        cLng > maxLng + padLng
      ) {
        continue;
      }
      if (isPointInPolygonLatLng(cLat, cLng, polygon)) {
        polyCells.set(cellKey, [q, r]);
      }
    }
  }

  for (const [q, r] of polyCells.values()) {
    if (nextSet.size >= maxTotalKeys) break;
    const [hcLat, hcLng] = axialToLatLng(q, r, effectiveTier);
    if (!isPointInPreferredHexes(hcLat, hcLng, nextSet, effectiveTier)) {
      nextSet.add(makeHexKey(effectiveTier, q, r));
    }
  }

  return healAndJoinPreferredHexKeys(Array.from(nextSet), maxTotalKeys);
}

export function isSpRegionSelected(preset: SpRegionPreset, preferredKeys: string[]): boolean {
  if (preferredKeys.length === 0) return false;
  return isPointInPreferredHexes(preset.lat, preset.lng, new Set(preferredKeys));
}

function unmarkPointCompletely(
  keySet: Set<string>,
  lat: number,
  lng: number,
  targetTier: HexTierId,
  maxTotalKeys = 4000
): void {
  const targetIdx = Math.max(0, tierIndexFineToCoarse(targetTier));
  const { q: tq, r: tr } = latLngToAxial(lat, lng, targetTier);
  unmarkHexCleanly(keySet, targetTier, tq, tr, maxTotalKeys);

  for (let i = 0; i < HEX_TIERS_FINE_TO_COARSE.length; i++) {
    const t = HEX_TIERS_FINE_TO_COARSE[i].id;
    const { q: cq, r: cr } = latLngToAxial(lat, lng, t);
    const k = makeHexKey(t, cq, cr);
    const ex = `!${k}`;
    if (i <= targetIdx) {
      keySet.delete(k);
      keySet.delete(ex);
    } else if (keySet.has(k) || keySet.has(ex)) {
      unmarkHexCleanly(keySet, t, cq, cr, maxTotalKeys);
    }
  }
}

export function toggleSpRegionPreset(
  currentKeys: string[],
  preset: SpRegionPreset,
  select: boolean,
  maxTotalKeys = 4000
): string[] {
  const nextSet = new Set(sanitizePreferredHexKeys(currentKeys));
  const { q, r } = latLngToAxial(preset.lat, preset.lng, preset.tier);
  if (select) {
    if (nextSet.size < maxTotalKeys) {
      nextSet.add(makeHexKey(preset.tier, q, r));
    }
    return healAndJoinPreferredHexKeys(Array.from(nextSet), maxTotalKeys);
  } else {
    unmarkPointCompletely(nextSet, preset.lat, preset.lng, preset.tier, maxTotalKeys);
    return Array.from(nextSet);
  }
}

export function applySpRegionPresetsBatch(
  currentKeys: string[],
  presets: SpRegionPreset[],
  select: boolean,
  maxTotalKeys = 4000
): string[] {
  const nextSet = new Set(sanitizePreferredHexKeys(currentKeys));
  if (presets.length === 0) return Array.from(nextSet);
  if (select) {
    for (const preset of presets) {
      const { q, r } = latLngToAxial(preset.lat, preset.lng, preset.tier);
      if (nextSet.size < maxTotalKeys) {
        nextSet.add(makeHexKey(preset.tier, q, r));
      }
    }
    return healAndJoinPreferredHexKeys(Array.from(nextSet), maxTotalKeys);
  } else {
    for (const preset of presets) {
      unmarkPointCompletely(nextSet, preset.lat, preset.lng, preset.tier, maxTotalKeys);
    }
    return Array.from(nextSet);
  }
}

export function summarizePreferredKeys(keys: string[]): {
  positive: number;
  excluded: number;
  macro: number;
  bairro: number;
  micro: number;
} {
  let positive = 0;
  let excluded = 0;
  let macro = 0;
  let bairro = 0;
  let micro = 0;
  for (const k of keys) {
    const p = parseHexKey(k);
    if (!p) continue;
    if (p.excluded) {
      excluded++;
      continue;
    }
    positive++;
    const def = TIER_MAP[p.tier];
    if (def.kind === 'macro') macro++;
    else if (def.kind === 'bairro') bairro++;
    else micro++;
  }
  return { positive, excluded, macro, bairro, micro };
}
