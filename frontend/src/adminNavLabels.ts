import type {Locale} from './i18n';

export const adminNavLabels = {
  'zh-CN': {operations:'订单与履约', customers:'客户与请购', catalog:'商品与分类', store:'供应与运营', platform:'平台管理'},
  'zh-TW': {operations:'訂單與履約', customers:'客戶與請購', catalog:'商品與分類', store:'供應與營運', platform:'平台管理'},
  'en-US': {operations:'Order fulfillment', customers:'Customers & requests', catalog:'Product catalog', store:'Store operations', platform:'Platform admin'},
  'ja-JP': {operations:'注文と配送', customers:'顧客と購入依頼', catalog:'商品とカテゴリ', store:'仕入れと販促', platform:'プラットフォーム管理'}
} satisfies Record<Locale, Record<string,string>>;
