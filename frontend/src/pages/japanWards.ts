import type {GeographicArea} from '../api';

// J-LIS snapshot in V34. Explicit memberships preserve gaps (e.g. Osaka)
// and exclude Tokyo special wards and similarly named municipalities.
const parents = new Map<string,string>();
const districts: Record<string,number[]> = {
  '01100': [1, 2, 3, 4, 5, 6, 7, 8, 9, 10], // 札幌市
  '04100': [1, 2, 3, 4, 5], // 仙台市
  '11100': [1, 2, 3, 4, 5, 6, 7, 8, 9, 10], // さいたま市
  '12100': [1, 2, 3, 4, 5, 6], // 千葉市
  '14100': [1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18], // 横浜市
  '14130': [31, 32, 33, 34, 35, 36, 37], // 川崎市
  '14150': [51, 52, 53], // 相模原市
  '15100': [1, 2, 3, 4, 5, 6, 7, 8], // 新潟市
  '22100': [1, 2, 3], // 静岡市
  '22130': [38, 39, 40], // 浜松市
  '23100': [1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16], // 名古屋市
  '26100': [1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11], // 京都市
  '27100': [2, 3, 4, 6, 7, 8, 9, 11, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28], // 大阪市
  '27140': [41, 42, 43, 44, 45, 46, 47], // 堺市
  '28100': [1, 2, 5, 6, 7, 8, 9, 10, 11], // 神戸市
  '33100': [1, 2, 3, 4], // 岡山市
  '34100': [1, 2, 3, 4, 5, 6, 7, 8], // 広島市
  '40100': [1, 3, 5, 6, 7, 8, 9], // 北九州市
  '40130': [31, 32, 33, 34, 35, 36, 37], // 福岡市
  '43100': [1, 2, 3, 4, 5], // 熊本市
};
for (const [city, wards] of Object.entries(districts)) {
  for (const suffix of wards) {
    parents.set('JP-' + city.slice(0,3) + String(suffix).padStart(2,'0'), 'JP-' + city);
  }
}

export function japanTree(rows:GeographicArea[], prefecture?:string) {
  const items = rows.filter(r => r.level === 3 && r.parentCode === prefecture &&
    /^JP-\d{5}$/.test(r.code) && r.code.slice(0,5) === prefecture);
  const codes = new Set(items.map(r => r.code));
  const wards = new Map<string,GeographicArea[]>();
  const roots = items.filter(row => {
    const parent = parents.get(row.code);
    if (!parent || !codes.has(parent)) return true;
    const children = wards.get(parent) ?? [];
    children.push(row);
    wards.set(parent,children);
    return false;
  });
  return {roots, wards, items, parentOf:(code:string)=>parents.get(code)};
}
