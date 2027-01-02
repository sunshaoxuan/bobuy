package com.bobbuy.service;

import com.bobbuy.model.*;
import com.bobbuy.repository.*;
import com.bobbuy.security.MerchantScope;
import com.bobbuy.api.response.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;
import java.time.Instant;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

@Service
public class ProductCatalogService {
 private final ProductRepository products;private final RecommendationItemRepository items;
 private final RecommendationImageRepository images;private final RecommendationPostRepository posts;
 private final UserRepository users;private final RecommendationTaxonomyService taxonomy;
 private final MediaBinaryService binaries;
 private final ProductCatalogRecoveryRepository recoveries;
 public ProductCatalogService(ProductRepository products,RecommendationItemRepository items,RecommendationImageRepository images,
  RecommendationPostRepository posts,UserRepository users,RecommendationTaxonomyService taxonomy,MediaBinaryService binaries,ProductCatalogRecoveryRepository recoveries){this.products=products;this.items=items;this.images=images;this.posts=posts;this.users=users;this.taxonomy=taxonomy;this.binaries=binaries;this.recoveries=recoveries;}
 @org.springframework.beans.factory.annotation.Autowired private MerchantProductPricing basis;
 public record Input(String productId,long version,Map<String,String> name,Map<String,String> description,String itemNumber,String brand,
  Map<String,String> specification,String model,String packaging,List<String> categoryIds,String supplierId,List<MediaGalleryItem> gallery,boolean translationsReviewed,String defaultImageSourceUrl,String managementNote,
  @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) MerchantProductBasis merchantBasis) {
  public Input(String productId,long version,Map<String,String> name,Map<String,String> description,String itemNumber,String brand,
  Map<String,String> specification,String model,String packaging,List<String> categoryIds,String supplierId,List<MediaGalleryItem> gallery,boolean translationsReviewed,String defaultImageSourceUrl,String managementNote){
   this(productId,version,name,description,itemNumber,brand,specification,model,packaging,categoryIds,supplierId,gallery,translationsReviewed,defaultImageSourceUrl,managementNote,null);
  }
  public Input(String productId,long version,Map<String,String> name,Map<String,String> description,String itemNumber,String brand,
   Map<String,String> specification,String model,String packaging,List<String> categoryIds,String supplierId,List<MediaGalleryItem> gallery,boolean translationsReviewed){
   this(productId,version,name,description,itemNumber,brand,specification,model,packaging,categoryIds,supplierId,gallery,translationsReviewed,null,null);
  }
 }
 public record Profile(Input value,boolean canonical,List<Long> sourceItemIds,String recoveryId) {public Profile(Input value,boolean canonical,List<Long> sourceItemIds){this(value,canonical,sourceItemIds,null);}}
 public record Proposal(Input value,List<String> changes,List<String> warnings,boolean translationOnly) {
  public Proposal(Input value,List<String> changes,List<String> warnings){this(value,changes,warnings,false);}
 }
 public record AuditSource(Long itemId,Long postId,long postVersion,boolean published,String title,String name,String itemNumber,String specification,
  java.math.BigDecimal referencePrice,java.math.BigDecimal originalPrice,java.math.BigDecimal discountAmount,
  java.time.LocalDate offerStart,java.time.LocalDate offerEnd,ReferenceOfferContext context,
  java.time.LocalDate couponStart,java.time.LocalDate couponEnd,String priceUnit,String offerNotes,
  RecommendationItem.SourceFacts sourceFacts) {}
 public record AuditRow(Profile current,ProductCatalogData originalCatalogData,List<AuditSource> sources) {}
 private static ApiException invalid(String key){return new ApiException(ErrorCode.INVALID_REQUEST,key);}
 private Long owner(){var id=MerchantScope.current();if(id==null)throw new ApiException(ErrorCode.FORBIDDEN,"error.auth.forbidden");return id;}
 private Product owned(String id,boolean lock){return (lock?products.lockById(id):products.findById(id)).filter(p->owner().equals(p.getMerchantId())).orElseThrow(()->new ApiException(ErrorCode.RESOURCE_NOT_FOUND,"error.product.not_found"));}
 private List<RecommendationItem> sources(String id){Long owner=owner();return items.findByProductIdInOrderById(List.of(id)).stream().filter(i->posts.findById(i.postId).map(p->owner.equals(p.merchantId)).orElse(false)).toList();}
 private Map<String,List<Long>> sourceIds(Collection<String> ids){
  return items.ownedSourceIds(ids,owner()).stream().collect(java.util.stream.Collectors.groupingBy(RecommendationItemRepository.ProductSourceId::getProductId,LinkedHashMap::new,java.util.stream.Collectors.mapping(RecommendationItemRepository.ProductSourceId::getSourceId,java.util.stream.Collectors.toList())));
 }
 public static String text(Map<String,String> values,String locale){return values==null?"":Objects.toString(values.get(locale),"");}
 public static String sourceHash(Product product){var data=product.getCatalogData();return hash(List.of(text(product.getName(),"ja-JP"),text(product.getDescription(),"ja-JP"),data==null?"":text(data.specification(),"ja-JP"),data==null?"":Objects.toString(data.model(),""),data==null?"":Objects.toString(data.packaging(),"")));}
 private static String hash(Object value){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsBytes(value)));}catch(Exception error){throw new IllegalStateException(error);}}
 public static boolean translationsCurrent(Product product){return product.getCatalogData()!=null&&sourceHash(product).equals(product.getCatalogData().translatedSource());}
 private Input input(Product product){var data=product.getCatalogData();return new Input(product.getId(),Objects.requireNonNullElse(product.getRecordVersion(),0L),Map.copyOf(product.getName()),Map.copyOf(product.getDescription()),product.getItemNumber(),product.getBrand(),data==null?Map.of():data.specification(),data==null?null:data.model(),data==null?null:data.packaging(),data==null?(product.getCategoryId()==null?List.of():List.of(product.getCategoryId())):data.categoryIds(),data==null?null:data.supplierId(),List.copyOf(product.getMediaGallery()),translationsCurrent(product),product.getDefaultImageSourceUrl(),product.getManagementNote(),basis==null?null:basis.read(product));}
 private Profile profile(Product p){var latest=recoveries.findTopByProductIdAndMerchantIdOrderByVersionAfterDesc(p.getId(),owner()).filter(r->Objects.equals(p.getRecordVersion(),r.versionAfter));return new Profile(input(p),p.getCatalogData()!=null,sources(p.getId()).stream().map(i->i.id).toList(),latest.map(r->r.id).orElse(null));}
 private Profile profile(Product p,List<Long> sourceIds,String recoveryId){return new Profile(input(p),p.getCatalogData()!=null,sourceIds,recoveryId);}
 @Transactional(readOnly=true) public Profile get(String id){return profile(owned(id,false));}
 public record ManagementNote(String managementNote){}
 @Transactional public ManagementNote saveManagementNote(String id,String previousNote,String note){
  if(note==null)throw invalid("master.invalid");
  var product=owned(id,true);
  String saved=product.getManagementNote();
  String replacement=note.isEmpty()?null:note;
  if(Objects.equals(saved,replacement))return new ManagementNote(saved);
  if(!Objects.equals(saved,previousNote))throw invalid("master.note_conflict");
  products.updateManagementNote(id,product.getMerchantId(),replacement);
  return new ManagementNote(replacement);
 }
 private ProductCatalogRecovery checkpoint(Product p,String restoredFrom){return checkpoint(p,restoredFrom,sourceIds(List.of(p.getId())).getOrDefault(p.getId(),List.of()));}
 private ProductCatalogRecovery checkpoint(Product p,String restoredFrom,List<Long> sourceIds){var r=new ProductCatalogRecovery();r.id=UUID.randomUUID().toString();r.merchantId=owner();r.productId=p.getId();r.createdAt=Instant.now();r.restoredFromId=restoredFrom;r.defaultImageSourceUrl=Objects.toString(p.getDefaultImageSourceUrl(),"");r.original=ProductCatalogRecovery.capture(p,sourceIds);return r;}
 private void retainCheckpoint(ProductCatalogRecovery r,Product p){r.versionAfter=p.getRecordVersion();recoveries.saveAndFlush(r);}
 @Transactional public Profile restore(String id,String checkpointId,long version,boolean reviewed){
  if(!reviewed)throw invalid("master.review_required");if(checkpointId==null||checkpointId.isBlank()||checkpointId.length()>36)throw invalid("master.conflict");users.lockById(owner()).orElseThrow();var p=owned(id,true);
  var prior=recoveries.findById(checkpointId).filter(r->owner().equals(r.merchantId)&&id.equals(r.productId)).orElseThrow(()->invalid("master.conflict"));
  if(!Objects.equals(p.getRecordVersion(),version)||prior.versionAfter!=version||!sourceIds(List.of(id)).getOrDefault(id,List.of()).equals(prior.original.sourceItemIds()))throw invalid("master.conflict");
  validateRestoredImages(prior.original.gallery());
  var redo=checkpoint(p,prior.id);prior.apply(p);taxonomy.removeRetiredAssignments(p);products.saveAndFlush(p);retainCheckpoint(redo,p);return profile(p);
 }
 /** Actual current values, not proposed corrections. Canonical=false requires separate rollback handling. */
 @Transactional(readOnly=true) public List<AuditRow> audit(){
  Long merchant=owner();var ownedProducts=products.findAll().stream().filter(p->merchant.equals(p.getMerchantId())).sorted(Comparator.comparing(Product::getId)).toList();
  if(ownedProducts.isEmpty())return List.of();
  var sourceItems=items.findByProductIdInOrderById(ownedProducts.stream().map(Product::getId).toList());
  var sourcePosts=posts.findAllById(sourceItems.stream().map(i->i.postId).distinct().toList()).stream().filter(p->merchant.equals(p.merchantId)).collect(java.util.stream.Collectors.toMap(p->p.id,p->p));
  var grouped=sourceItems.stream().filter(i->sourcePosts.containsKey(i.postId)).collect(java.util.stream.Collectors.groupingBy(i->i.productId));
  return ownedProducts.stream().map(p->{
   var source=grouped.getOrDefault(p.getId(),List.of());
   return new AuditRow(new Profile(input(p),p.getCatalogData()!=null,source.stream().map(i->i.id).toList()),p.getCatalogData(),source.stream().map(i->{
    var post=sourcePosts.get(i.postId);
    return new AuditSource(i.id,i.postId,post.version,post.published,post.title,i.name,i.itemNumber,i.specification,i.publicationSnapshot==null?null:i.publicationSnapshot.referencePrice(),i.publicationSnapshot==null?null:i.publicationSnapshot.originalPrice(),i.publicationSnapshot==null?null:i.publicationSnapshot.discountAmount(),i.publicationSnapshot==null?null:i.publicationSnapshot.offerStart(),i.publicationSnapshot==null?null:i.publicationSnapshot.offerEnd(),i.referenceContext,
     i.couponStart,i.couponEnd,i.priceUnit,i.offerNotes,new RecommendationItem.SourceFacts(i.name,i.itemNumber,i.specification,i.description,Map.copyOf(i.translations),i.translatedSource));
   }).toList());
  }).toList();
 }
 @Transactional(readOnly=true) public List<Proposal> proposals(){return products.findAll().stream().filter(p->owner().equals(p.getMerchantId())).sorted(Comparator.comparing(Product::getId)).map(this::propose).toList();}
 private Proposal propose(Product product){
  var current=input(product);var source=sources(product.getId());var changes=new ArrayList<String>();var warnings=new ArrayList<String>();
  var preferred=source.stream().filter(i->i.postId.toString().equals(product.getAttributes().get("recommendationSourceIssue"))).findFirst().orElse(source.isEmpty()?null:source.get(0));
  if(preferred==null)return new Proposal(current,List.of(),List.of("master.no_source"));
  var names=new HashMap<>(current.name());var descriptions=new HashMap<>(current.description());var specifications=new HashMap<String,String>(current.specification());
  names.putIfAbsent("ja-JP",preferred.name);if(preferred.specification!=null)specifications.putIfAbsent("ja-JP",preferred.specification);
  if(preferred.description!=null&&text(descriptions,"ja-JP").isBlank())descriptions.put("ja-JP",preferred.description);
  boolean reviewed="REVIEWED".equals(preferred.getTranslationStatus());
  if(reviewed)for(var entry:preferred.translations.entrySet()){
   String locale=entry.getKey();var translated=entry.getValue();String existing=text(names,locale),pure=Objects.toString(translated.name(),"");
   if(existing.isBlank()||existing.equals(pure+"（"+preferred.name+"）"))names.put(locale,pure);
   else if(!existing.equals(pure))warnings.add("master.name_conflict:"+locale);
   if(translated.specification()!=null)specifications.putIfAbsent(locale,translated.specification());
   if(text(descriptions,locale).isBlank()&&translated.description()!=null)descriptions.put(locale,translated.description());
  }
  var gallery=new ArrayList<MediaGalleryItem>();var original=current.gallery();
  if(original.isEmpty())for(var picture:preferred.gallery)gallery.add(media(picture));
  else for(var originalMedia:original){var match=source.stream().flatMap(i->i.gallery.stream()).filter(p->p.url().equals(originalMedia.getUrl())).findFirst();
   // Keep existing media/order; supplement provenance only for the exact URL.
   if((originalMedia.getSourceUrl()==null||originalMedia.getSourceUrl().isBlank())&&match.isPresent())gallery.add(media(match.get()));else gallery.add(originalMedia);
  }
  if(source.stream().anyMatch(i->!Objects.equals(i.specification,preferred.specification)||!i.categoryIds.equals(preferred.categoryIds)))warnings.add("master.source_conflict");
  var categories=taxonomy.currentIds(current.categoryIds().isEmpty()?preferred.categoryIds:current.categoryIds(),product.getMerchantId());
  String supplier=current.supplierId()==null?preferred.supplierId:current.supplierId();
  var candidate=new Input(current.productId(),current.version(),names,descriptions,current.itemNumber()==null?preferred.itemNumber:current.itemNumber(),current.brand(),specifications,current.model(),current.packaging(),categories,supplier,gallery,reviewed||current.translationsReviewed(),current.defaultImageSourceUrl(),current.managementNote(),current.merchantBasis());
  if(!names.equals(current.name()))changes.add("master.names");if(!descriptions.equals(current.description()))changes.add("master.descriptions");
  if(!specifications.equals(current.specification()))changes.add("master.specifications");if(!categories.equals(current.categoryIds()))changes.add("master.categories");if(!Objects.equals(supplier,current.supplierId()))changes.add("master.supplier");
  var mapper=new com.fasterxml.jackson.databind.ObjectMapper();
  if(!mapper.valueToTree(gallery).equals(mapper.valueToTree(current.gallery())))changes.add("master.provenance");
  if(product.getCatalogData()==null)changes.add("master.canonical_save");return new Proposal(candidate,changes,warnings);
 }
 public static MediaGalleryItem media(RecommendationItem.Picture p){var media=new MediaGalleryItem(p.url(),MediaType.IMAGE,Map.of("ja-JP",Objects.toString(p.label(),"")),true,p.sourceUrl(),java.net.URI.create(p.sourceUrl()).getHost(),"OFFICIAL_PRODUCT");media.setSha256(p.hash());return media;}
 private static Map<String,String> clean(Map<String,String> values,int limit){
  if(values==null||values.size()>4||!Set.of("ja-JP","zh-CN","zh-TW","en-US").containsAll(values.keySet()))throw invalid("master.invalid");
  var result=new HashMap<String,String>();for(var entry:values.entrySet()){if(entry.getValue()==null||entry.getValue().length()>limit)throw invalid("master.invalid");if(!entry.getValue().isBlank())result.put(entry.getKey(),entry.getValue().trim());}return result;
 }
 private static boolean validImageSource(String source){
  if(source==null||source.length()>2048||!source.equals(source.strip()))return false;
  try{var uri=java.net.URI.create(source);return "https".equals(uri.getScheme())&&uri.getHost()!=null&&uri.getRawUserInfo()==null&&uri.getRawQuery()==null&&uri.getRawFragment()==null;}catch(IllegalArgumentException e){return false;}
 }
 private Set<String> newImageIds(List<MediaGalleryItem> gallery,Product product,boolean rejectMalformed){
  if(gallery.isEmpty())return Set.of();
  var urls=product.getMediaGallery().stream().map(MediaGalleryItem::getUrl).collect(java.util.stream.Collectors.toSet());
  var ids=new LinkedHashSet<String>();
  String prefix="/api/storefront/recommendation-images/";
  for(var picture:gallery){
   if(picture!=null&&urls.contains(picture.getUrl()))continue;
   if(picture!=null&&picture.getUrl()!=null&&picture.getUrl().startsWith(prefix))ids.add(picture.getUrl().substring(prefix.length()));
   else if(rejectMalformed)throw invalid("gallery.invalid");
  }
  return ids;
 }
 private void validateOwnedImages(List<MediaGalleryItem> gallery,Product product,boolean rejectMalformed){var ids=newImageIds(gallery,product,rejectMalformed);if(!ids.isEmpty()&&!new HashSet<>(images.ownedIds(owner(),ids)).equals(ids))throw invalid(rejectMalformed?"gallery.invalid":"master.image_source");}
 private void validateRestoredImages(List<MediaGalleryItem> gallery){String prefix="/api/storefront/recommendation-images/";var ids=gallery.stream().filter(Objects::nonNull).map(MediaGalleryItem::getUrl).filter(Objects::nonNull).filter(url->url.startsWith(prefix)).map(url->url.substring(prefix.length())).collect(java.util.stream.Collectors.toCollection(LinkedHashSet::new));if(!ids.isEmpty()&&!new HashSet<>(images.ownedIds(owner(),ids)).equals(ids))throw invalid("master.image_source");}
 private void validate(Input value,Product product){
  if(value==null||value.categoryIds()==null||value.categoryIds().size()>32||new HashSet<>(value.categoryIds()).size()!=value.categoryIds().size()||value.gallery()==null||value.gallery().size()>100)throw invalid("master.invalid");
  if(value.defaultImageSourceUrl()!=null&&!value.defaultImageSourceUrl().isEmpty()&&!validImageSource(value.defaultImageSourceUrl()))throw invalid("master.image_source");
  var names=clean(value.name(),400);clean(value.description(),8000);clean(value.specification(),1000);
  String ja=text(names,"ja-JP");if(ja.isBlank())throw invalid("master.japanese_required");
  if(names.entrySet().stream().anyMatch(e->!e.getKey().equals("ja-JP")&&e.getValue().endsWith("（"+ja+"）")))throw invalid("master.pure_name");
  if((value.itemNumber()!=null&&value.itemNumber().length()>100)||(value.brand()!=null&&value.brand().length()>200)||(value.model()!=null&&value.model().length()>300)||(value.packaging()!=null&&value.packaging().length()>1000))throw invalid("master.invalid");
  taxonomy.validate(value.categoryIds(),value.supplierId(),false);var urls=new HashSet<String>();
  for(var picture:value.gallery()){
   // Preserve an unchanged video already supplied by this owner during manual creation.
   // This is not an upload/admission path for a new video or a changed URL.
   boolean retainedManualVideo=picture!=null&&picture.getType()==MediaType.VIDEO&&"USER_PROVIDED_URL".equals(picture.getSourceType())&&product.getMediaGallery().contains(picture);
   if(picture==null||picture.getType()!=MediaType.IMAGE&&!retainedManualVideo||!urls.add(picture.getUrl()))throw invalid("gallery.invalid");
   boolean userProvided="USER_PROVIDED".equals(picture.getSourceType())&&picture.getSha256()!=null&&Objects.equals(picture.getSourceUrl(),"urn:bobuy:user-upload:"+picture.getSha256());
   if(!userProvided)try{var uri=java.net.URI.create(picture.getSourceUrl());if(!"https".equals(uri.getScheme())||uri.getHost()==null||uri.getUserInfo()!=null||uri.getRawQuery()!=null||uri.getRawFragment()!=null||picture.getSourceUrl().length()>2048)throw new IllegalArgumentException();}catch(Exception e){throw invalid("master.image_source");}
  }
 }
 private boolean translationOnly(Input current,Input value){
  var translated=new Input(current.productId(),current.version(),value.name(),value.description(),current.itemNumber(),
   current.brand(),value.specification(),current.model(),current.packaging(),current.categoryIds(),current.supplierId(),
   current.gallery(),current.translationsReviewed(),current.defaultImageSourceUrl(),current.managementNote(),current.merchantBasis());
  return current.translationsReviewed()&&translated.equals(value)&&!current.equals(value)
   &&text(current.name(),"ja-JP").equals(text(value.name(),"ja-JP"))
   &&text(current.description(),"ja-JP").equals(text(value.description(),"ja-JP"))
   &&text(current.specification(),"ja-JP").equals(text(value.specification(),"ja-JP"));
 }
 @Transactional(readOnly=true) public List<Proposal> preview(List<Input> values){
  if(values==null||values.isEmpty()||values.size()>500)throw invalid("master.invalid");
  var ids=new HashSet<String>();
  return values.stream().map(value->{
   if(value==null||value.productId()==null||value.productId().isBlank()||!ids.add(value.productId()))throw invalid("master.invalid");
   var p=owned(value.productId(),false);
   if(!Objects.equals(p.getRecordVersion(),value.version()))throw invalid("master.conflict");
   validate(value,p);
   validateOwnedImages(value.gallery(),p,true);
   return new Proposal(value,List.of("master.canonical_save"),List.of(),translationOnly(input(p),value));
  }).toList();
 }
 @Transactional public List<Profile> save(List<Input> values,boolean reviewed){
  if(!reviewed)throw invalid("master.review_required");return saveValidated(values,null,null,false);
 }
 @Transactional public List<Profile> saveTranslations(List<Input> values){
  return saveValidated(values,null,null,true);
 }
 /** Internal AI path: immutable server job proof, never an HTTP reviewed flag or human-review claim. */
 @Transactional public List<Profile> saveAutomated(CostcoOnboardingJob job,CostcoOnboardingDecision.Candidate candidate,String candidateHash,List<Input> values){
  if(job==null||candidate==null||candidate.target()==null||job.state()!=CostcoOnboardingJob.State.COMMITTING||!Long.valueOf(job.merchantId()).equals(owner())
   ||!CostcoNumberOnboardingService.candidateHash(candidate).equals(candidateHash)||values==null||values.size()!=1||values.get(0)==null||values.get(0).translationsReviewed())throw invalid("master.review_required");
  var last=job.decisions().isEmpty()?null:job.decisions().get(job.decisions().size()-1);
  if(last==null||last.stage()!=CostcoOnboardingDecision.Stage.ADMISSION||last.verdict()!=CostcoOnboardingDecision.Verdict.ACCEPT||last.trace()==null
   ||!CostcoNumberOnboardingService.REQUIRED_NODE.equals(last.endpoint())||!job.inputHash().equals(last.inputHash())||last.candidate()==null||!candidateHash.equals(CostcoNumberOnboardingService.candidateHash(last.candidate())))throw invalid("master.review_required");
  var input=values.get(0);if(!candidate.target().productId().equals(input.productId())||candidate.target().version()!=input.version()||!job.supplierId().equals(input.supplierId())
   ||!Objects.equals(input.itemNumber(),candidate.itemNumber())||!Objects.equals(input.name(),candidate.translatedNames()))throw invalid("master.invalid");
  return saveValidated(values,job,candidate,false);
 }
 private List<Profile> saveValidated(List<Input> values,CostcoOnboardingJob automaticJob,CostcoOnboardingDecision.Candidate automaticCandidate,boolean translationsOnly){
  boolean automated=automaticJob!=null;users.lockById(owner()).orElseThrow();
  if(values==null||values.isEmpty()||values.size()>500||values.stream().anyMatch(v->v==null||v.productId()==null||v.productId().isBlank())||values.stream().map(Input::productId).distinct().count()!=values.size())throw invalid("master.invalid");
  var locked=new LinkedHashMap<String,Product>();
  var ordered=values.stream().sorted(Comparator.comparing(Input::productId)).toList();
  var requiredImages=new LinkedHashSet<String>();
  for(var value:ordered){
   var p=owned(value.productId(),true);
   if(!Objects.equals(p.getRecordVersion(),value.version()))throw invalid("master.conflict");
   validate(value,p);
   if(translationsOnly&&!translationOnly(input(p),value))throw invalid("master.review_required");
   requiredImages.addAll(newImageIds(value.gallery(),p,true));locked.put(value.productId(),p);
  }
  if(!requiredImages.isEmpty()){
   var imageIds=new ArrayList<>(requiredImages);
   long merchant=owner();
   for(int start=0;start<imageIds.size();start+=1000){
    var group=imageIds.subList(start,Math.min(start+1000,imageIds.size()));
    if(images.ownedIds(merchant,group).size()!=group.size())throw invalid("gallery.invalid");
   }
  }
  var sources=sourceIds(locked.keySet());var pending=new ArrayList<ProductCatalogRecovery>();for(var value:ordered){
   var p=locked.get(value.productId());
   if(automated){
    if(!sourceHash(p).equals(automaticCandidate.target().sourceHash())||p.getCatalogData()==null||!automaticJob.supplierId().equals(p.getCatalogData().supplierId())||!automaticJob.market().equals(p.getAttributes().get("sourceMarket")))throw invalid("master.conflict");
    var specification=new LinkedHashMap<>(p.getCatalogData().specification());if(automaticCandidate.specification()!=null)specification.put("ja-JP",automaticCandidate.specification());
    if(!Objects.equals(value.specification(),specification)||!Objects.equals(value.description(),p.getDescription())||!Objects.equals(value.brand(),automaticCandidate.brand()==null?p.getBrand():automaticCandidate.brand())
     ||!Objects.equals(value.model(),automaticCandidate.model()==null?p.getCatalogData().model():automaticCandidate.model())||!Objects.equals(value.packaging(),automaticCandidate.packaging()==null?p.getCatalogData().packaging():automaticCandidate.packaging()))throw invalid("master.invalid");
   }
   var recovery=checkpoint(p,null,sources.getOrDefault(p.getId(),List.of()));
   if(!automated && !translationsOnly && value.merchantBasis()!=null)basis.apply(p,value.merchantBasis());
   p.setName(clean(value.name(),400));p.setDescription(clean(value.description(),8000));p.setItemNumber(value.itemNumber());p.setBrand(value.brand());p.setCategoryId(value.categoryIds().isEmpty()?null:value.categoryIds().get(0));p.setMediaGallery(new ArrayList<>(value.gallery()));
   if(!automated&&value.defaultImageSourceUrl()!=null)
    p.setDefaultImageSourceUrl(value.defaultImageSourceUrl().isEmpty()?null:value.defaultImageSourceUrl());
   p.setCatalogData(new ProductCatalogData(clean(value.specification(),1000),value.model(),value.packaging(),List.copyOf(value.categoryIds()),value.supplierId(),null,automated?null:owner(),automated?null:Instant.now()));
   if(!automated&&value.translationsReviewed()){var d=p.getCatalogData();p.setCatalogData(new ProductCatalogData(d.specification(),d.model(),d.packaging(),d.categoryIds(),d.supplierId(),sourceHash(p),d.reviewedBy(),d.reviewedAt()));}
   products.save(p);pending.add(recovery);
  }
  products.flush();for(var recovery:pending)recovery.versionAfter=locked.get(recovery.productId).getRecordVersion();recoveries.saveAllAndFlush(pending);
  var recoveryByProduct=pending.stream().collect(java.util.stream.Collectors.toMap(r->r.productId,r->r.id));
  return ordered.stream().map(v->{var p=locked.get(v.productId());return profile(p,sources.getOrDefault(p.getId(),List.of()),recoveryByProduct.get(p.getId()));}).toList();
 }
 @Transactional public MediaGalleryItem upload(String id,RecommendationImageValidator.Image image,String sourceUrl,String label,Boolean verified){
  owned(id,false);if(!Boolean.TRUE.equals(verified))throw invalid("gallery.verification_required");
  if(label==null||label.isBlank()||label.length()>200)throw invalid("gallery.label_invalid");
  if(!validImageSource(sourceUrl))throw invalid("gallery.source_invalid");
  var blob=images.findByMerchantIdAndImageHash(owner(),image.hash()).map(existing->binaries.reuse(existing,image.content())).orElseGet(()->{var value=new RecommendationImage();value.id=UUID.randomUUID().toString();value.merchantId=owner();value.imageHash=image.hash();value.contentType=image.contentType();value.content=image.content();return binaries.persist(value);});
  return media(new RecommendationItem.Picture(blob.id,"/api/storefront/recommendation-images/"+blob.id,image.hash(),sourceUrl,sourceUrl,label,Instant.now()));
 }
}
