package com.bobbuy.service;

import com.bobbuy.model.Category;
import com.bobbuy.model.Product;
import com.bobbuy.model.OrderHeader;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.regex.Pattern;
import com.bobbuy.service.MerchantPicking.Portion;
import jakarta.persistence.EntityManager;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class MobilePicking {
    public record Row(UUID profileId, String customer, long orderId, long lineId, String categoryId,
                      Map<String,String> category, Map<String,String> product, MerchantPurchases.Item item,
                      int requested, int pending, int shortage, List<Portion> portions) {}
    public record View(boolean legacy, boolean writable, List<Row> rows) {}

    private final MerchantPicking picking;
    private final MerchantWorkScope scope;
    private final TripAdmission admission;
    private final JdbcClient db;
    private final EntityManager em;

    public MobilePicking(MerchantPicking picking, MerchantWorkScope scope, TripAdmission admission,
                         JdbcClient db, EntityManager em) {
        this.picking = picking;
        this.scope = scope;
        this.admission = admission;
        this.db = db;
        this.em = em;
    }

    private static final Pattern INTERNAL = Pattern.compile(
            "(?i)(?:[a-f0-9-]{16,}|[a-z]\\d{4,}|(?:profile|customer|user|member|account|draft|order|id|uid)[-_: ]*\\d+)");
    private static final Pattern NAME = Pattern.compile("[\\p{L}\\p{M}\\p{So}\\p{Sk}\\p{Nd}\\u200D .·・’'-]+");
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("MM/dd HH:mm:ss",Locale.ROOT);

    static String displayName(String alias) {
        if (alias == null) return "";
        String name = alias.split("[（(]",2)[0].strip().replaceAll("\\s+", " ");
        if (!NAME.matcher(name).matches() || INTERNAL.matcher(name).matches()
                || name.codePoints().filter(Character::isDigit).count() >= 5
                || name.codePoints().noneMatch(Character::isLetter)) return "";
        return name;
    }

    private Map<UUID,String> labels(long owner, List<MerchantPicking.Row> board) {
        var labels = new HashMap<UUID,String>();
        var counts = new HashMap<String,Integer>();
        for (var row : board) {
            labels.computeIfAbsent(row.demand().profileId(), id -> {
                var name = displayName(db.sql("""
                        select alias from bb_merchant_customer_profile where merchant_id=? and id=?
                        """).params(owner,id).query(String.class).single());
                counts.merge(name.toLowerCase(Locale.ROOT),1,Integer::sum);
                return name;
            });
        }
        // Keep one label per profile across all projections, even with several orders.
        var first = new HashMap<UUID,LocalDateTime>();
        for (var row : board) {
            var d = row.demand();
            var name = labels.get(d.profileId());
            if (counts.get(name.toLowerCase(Locale.ROOT)) < 2 && !name.isEmpty()) continue;
            var created = em.find(OrderHeader.class,d.target().orderId()).getCreatedAt();
            if (created != null) first.merge(d.profileId(),created,(a,b) -> a.isBefore(b) ? a : b);
        }
        first.forEach((id,time) -> labels.compute(id,(key,name) -> name+" · "+TIME.format(time)));
        return labels;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public View view(long tripId) {
        long owner = scope.legacyTrip(tripId).merchantId();
        var mode = admission.effectiveMode(tripId);
        if (mode == TripAdmission.Mode.LEGACY) return new View(true,false,List.of());
        boolean writable = mode == TripAdmission.Mode.ACTIVE;
        var board = picking.board(tripId).rows();
        var customers = labels(owner,board);
        var rows = new ArrayList<Row>();
        for (var r : board) {
            var d = r.demand();
            var b = d.balance();
            var customer = customers.get(d.profileId());
            var product = em.find(Product.class,r.item().productId());
            var category = r.categoryId().isBlank() ? null : em.find(Category.class,r.categoryId());
            rows.add(new Row(d.profileId(),customer,d.target().orderId(),d.target().lineId(),r.categoryId(),
                    category != null && Objects.equals(category.getMerchantId(),owner) ? category.getName() : Map.of(),
                    product != null && Objects.equals(product.getMerchantId(),owner) ? product.getName() : Map.of(),
                    r.item(),b.requested(),b.pending(),b.shortage(),r.portions()));
        }
        return new View(false,writable,List.copyOf(rows));
    }
}
