/** Product name, specification and introduction: current language, then Japanese, then any stored value. */
export function productLocaleText(values:Record<string,string>|null|undefined,locale:string){
 const map=values??{};
 const stored=(key:string)=>{const value=map[key];return typeof value==='string'&&value.trim()?value:'';};
 const direct=stored(locale);
 if(direct)return {value:direct,language:locale};
 const japanese=stored('ja-JP');
 if(japanese)return {value:japanese,language:'ja-JP'};
 for(const key of ['zh-CN','zh-TW','en-US']){const value=stored(key);if(value)return {value,language:key};}
 for(const key of Object.keys(map)){const value=stored(key);if(value)return {value,language:key};}
 return {value:'',language:undefined as string|undefined};
}
