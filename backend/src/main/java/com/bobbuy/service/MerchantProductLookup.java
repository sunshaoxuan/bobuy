package com.bobbuy.service;

import com.bobbuy.api.response.ApiException;
import com.bobbuy.api.response.ErrorCode;
import com.bobbuy.model.*;
import com.bobbuy.repository.ProductRepository;
import com.bobbuy.security.MerchantScope;
import java.math.BigDecimal;
import java.text.Normalizer;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
public class MerchantProductLookup {
    public record Choice(String id, Map<String,String> name, String number, String brand,
                         Map<String,String> specification, String model, String packaging, String unit,
                         String currency, BigDecimal price, String image, String reason) {}
    public record Page(List<Choice> items, int total, boolean hasNext) {}
    private record Hit(Product product, int rank, String number) {}
    private final ProductRepository products;
    private final ProductSaleService sales;

    public MerchantProductLookup(ProductRepository products, ProductSaleService sales) {
        this.products = products;
        this.sales = sales;
    }

    private long owner() {
        Long id = MerchantScope.current();
        if (id == null) throw new ApiException(ErrorCode.FORBIDDEN, "需要商家身份");
        return id;
    }

    List<Product> catalog() {
        long merchant = owner();
        return products.findByMerchantId(merchant).stream()
            .filter(p -> Objects.equals(merchant,p.getMerchantId()) && !p.isDeleted()).toList();
    }

    public Page search(String q, int page, int size, String currency, String productId) {
        if (page < 0 || size < 1 || size > 50 || q.length() > 400)
            throw new ApiException(ErrorCode.INVALID_REQUEST, "检索参数无效");
        if (productId != null) {
            long merchant = owner();
            var items = products.findById(productId).stream()
                .filter(p -> Objects.equals(merchant,p.getMerchantId()) && !p.isDeleted())
                .map(p -> choice(p,currency)).toList();
            return new Page(items,items.size(),false);
        }
        String query = normalize(q);
        String[] terms = query.split(" +");
        var hits = catalog().stream().map(p -> match(p,terms))
            .filter(Objects::nonNull)
            .sorted(Comparator.comparingInt(Hit::rank).thenComparing(Hit::number).thenComparing(h -> h.product().getId()))
            .toList();
        long offset = (long)page * size;
        var items = hits.stream().skip(offset).limit(size).map(h -> choice(h.product(),currency)).toList();
        return new Page(items,hits.size(),offset + size < hits.size());
    }

    private static String normalize(String value) {
        return Normalizer.normalize(Objects.toString(value,""),Normalizer.Form.NFKC)
            .toLowerCase(Locale.ROOT).strip().replaceAll("\\s+"," ")
            .replaceAll("(?<=\\d) +(?=(?:kg|mg|g|ml|l|oz|lb|克|千克|毫升|升)(?![a-z]))","");
    }

    private static Hit match(Product p, String[] terms) {
        String number = normalize(p.getItemNumber());
        if (terms[0].isEmpty()) return new Hit(p,0,number);
        var data = p.getCatalogData();
        String names = normalize(String.join("\n",p.getName().values()));
        var attributes = p.getAttributes();
        String aliases = attributes == null ? "" : normalize(String.join("\n",
            attributes.getOrDefault("alias",""),attributes.getOrDefault("aliases",""),attributes.getOrDefault("别名","")));
        String extra = normalize(String.join("\n",Objects.toString(p.getBrand(),""),data == null ? "" : Objects.toString(data.model(),""),
            data == null ? "" : Objects.toString(data.packaging(),""),p.getSale() == null ? "" : Objects.toString(p.getSale().unit(),""),
            data == null || data.specification() == null ? "" : String.join("\n",data.specification().values())));
        int rank = 4;
        for (String term : terms) {
            if (number.equals(term)) rank = 0;
            else if (number.startsWith(term)) rank = Math.min(rank,1);
            else if (names.contains(term)) rank = Math.min(rank,2);
            else if (aliases.contains(term)) rank = Math.min(rank,3);
            else if (!extra.contains(term) && !number.contains(term)) return null;
        }
        return new Hit(p,rank,number);
    }

    public static boolean enabled(Product product) {
        return product.publiclyCartEnabled() && (product.getSale() == null || product.getSale().enabled());
    }

    private Choice choice(Product product, String currency) {
        var data = product.getCatalogData();
        var sale = product.getSale();
        String code = product.getCurrency();
        String reason = !enabled(product) ? "disabled" :
            (currency != null && !currency.equals(code) || sale != null && !Objects.equals(code,sale.currency())) ? "currency" : null;
        String image = product.getMediaGallery().stream()
            .filter(i -> i.isVisible() && i.getType() == MediaType.IMAGE)
            .map(MediaGalleryItem::getUrl).filter(Objects::nonNull).findFirst().orElse(null);
        var price = sales.quote(product).filter(q -> Objects.equals(q.currency(),code)).map(ProductSaleService.Quote::amount);
        return new Choice(product.getId(),product.getName(),product.getItemNumber(),product.getBrand(),
            data == null ? null : data.specification(),data == null ? null : data.model(),
            data == null ? null : data.packaging(),sale == null ? null : sale.unit(),code,price.orElse(null),image,reason);
    }
}
