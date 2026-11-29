import {productFactText} from './productFactText';
import type {RecommendationItem} from './api';

function stored(value:string|null|undefined){return typeof value==='string'&&value.trim()?value:'';}

/** Current language, then Japanese, then any stored language. Review status is not a display gate. */
export function recommendationText(item:RecommendationItem,locale:string){
 const translations=item.translations??{};
 const current=(key:'name'|'specification'|'description'|'offerNotes')=>locale==='ja-JP'?'':stored(translations[locale]?.[key]);
 const japanese=(key:'name'|'specification'|'description'|'offerNotes')=>stored(item[key]);
 const other=(key:'name'|'specification'|'description'|'offerNotes')=>{for(const text of Object.values(translations)){const value=stored(text?.[key]);if(value)return value;}return '';};
 const raw=(key:'name'|'specification'|'description'|'offerNotes')=>current(key)||japanese(key)||other(key);
 const localeName=current('name'),jaName=japanese('name');
 const primaryName=localeName||jaName||other('name');
 const showOriginal=!!localeName&&!!jaName&&localeName.trim()!==jaName.trim();
 const sourceFields=locale==='ja-JP'?[]:(['name','specification','description','offerNotes'] as const).filter(key=>{
  if(!japanese(key)||current(key))return false;
  return key!=='specification'||productFactText(item[key],locale)===item[key];
 });
 const field=(key:'specification'|'description'|'offerNotes')=>key==='specification'?productFactText(raw(key),locale):raw(key);
 return {name:showOriginal?`${localeName}（${jaName}）`:primaryName,primaryName,originalName:showOriginal?jaName:undefined,
  specification:field('specification'),description:field('description'),
  offerNotes:field('offerNotes'),sourceFields,missing:locale!=='ja-JP'&&(!localeName||sourceFields.length>0)};
}
