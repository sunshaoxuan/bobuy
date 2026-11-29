package com.bobbuy.service;
import com.bobbuy.model.RecommendationItem;
import java.util.*;
/** Stored languages are product text. Review markers do not hide them. */
public final class RecommendationText {
 private RecommendationText(){}
 public static Map<String,String> names(RecommendationItem item){
  var names=new HashMap<String,String>();names.put("ja-JP",item.name);
  if(item.translations!=null)item.translations.forEach((locale,text)->{if(text!=null&&text.name()!=null&&!text.name().isBlank())names.put(locale,text.name().trim()+"（"+item.name+"）");});
  return names;
 }
 public static Map<String,String> descriptions(RecommendationItem item){
  var values=new HashMap<String,String>();values.put("ja-JP",Objects.toString(item.description,""));
  if(item.translations!=null)item.translations.forEach((locale,text)->{if(text!=null)values.put(locale,Objects.toString(text.description(),""));});
  return values;
 }
}
