package com.bobbuy.service;
import com.bobbuy.model.*;
import java.util.*;
/** Copies stored product languages onto a detached recommendation DTO. */
public final class ProductCatalogProjection {
 private ProductCatalogProjection(){}
 public static void apply(RecommendationItem item,RecommendationItem original,Product product){
  if(product==null||product.getCatalogData()==null)return;var data=product.getCatalogData();item.catalogDriven=true;
  item.sourcePrice=original.sourcePrice;
  var originalTranslations=original.translations==null?Map.<String,RecommendationItem.Text>of():Map.copyOf(original.translations);
  item.name=ProductCatalogService.text(product.getName(),"ja-JP");item.itemNumber=product.getItemNumber();
  item.specification=ProductCatalogService.text(data.specification(),"ja-JP");item.description=ProductCatalogService.text(product.getDescription(),"ja-JP");
  item.categoryIds=List.copyOf(data.categoryIds());item.supplierId=data.supplierId();item.brand=product.getBrand();item.model=data.model();item.packaging=data.packaging();
  var translations=new HashMap<String,RecommendationItem.Text>();
  for(String locale:List.of("zh-CN","zh-TW","en-US")){
   String name=ProductCatalogService.text(product.getName(),locale),specification=ProductCatalogService.text(data.specification(),locale),description=ProductCatalogService.text(product.getDescription(),locale);
   if(name.isBlank()&&specification.isBlank()&&description.isBlank())continue;
   var sourceText=originalTranslations.get(locale);
   translations.put(locale,new RecommendationItem.Text(name.isBlank()?null:name,specification.isBlank()?null:specification,description.isBlank()?null:description,sourceText==null?null:sourceText.offerNotes()));
  }
  item.translations=translations;item.translatedSource=item.getTranslationSource();
  item.gallery=product.getMediaGallery().stream().filter(p->p.getType()==MediaType.IMAGE&&p.isVisible()).map(p->{String key=Objects.toString(p.getSha256(),UUID.nameUUIDFromBytes(p.getUrl().getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString());return new RecommendationItem.Picture(key,p.getUrl(),p.getSha256(),p.getSourceUrl(),p.getUrl(),ProductCatalogService.text(p.getTitle(),"ja-JP"),data.reviewedAt());}).toList();
 }
}
