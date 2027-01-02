package com.bobbuy.fees;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;

import com.bobbuy.api.response.ApiException;
import com.bobbuy.api.response.ErrorCode;
import com.bobbuy.security.BobbuyAuthenticatedUser;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class FeeRules {
    public enum Mode { FREIGHT, PER_PACKAGE, PERCENT, FREE, INHERIT }
    public record Rate(Mode mode, @JsonDeserialize(using = WholeNumber.class) Long yen, BigDecimal percent) {
        void validate(boolean base, boolean freight) {
            require(mode != null && (yen == null || yen >= 0));
            require(switch (mode) {
                case FREIGHT, PER_PACKAGE -> freight == (mode == Mode.FREIGHT) && yen != null && percent == null;
                case PERCENT -> !freight && yen == null && percent != null && percent.signum() >= 0
                        && percent.scale() <= 6 && percent.compareTo(BigDecimal.valueOf(1_000_000)) < 0;
                case FREE -> !freight && yen == null && percent == null;
                case INHERIT -> !base && yen == null && percent == null;
            });
        }
    }
    public record Change(@JsonDeserialize(using = WholeNumber.class) Long expectedVersion, Rate rate) {}
    public record Revision(long version, Instant effectiveAt, long actorId, Rate rate) {}
    public record Selection(String areaCode, Revision base, Revision agreement, Revision effective) {}
    public record FreightRow(String areaCode, @JsonDeserialize(using = WholeNumber.class) Long version,
                             @JsonDeserialize(using = WholeNumber.class) Long yen) {}
    public record FreightSheet(String prefecture, List<FreightRow> rows) {}
    record Owner(long id, boolean admin) {}

    private final JdbcTemplate db;
    public FeeRules(JdbcTemplate db) { this.db = db; }

    static void require(boolean valid) {
        if (!valid) throw new ApiException(ErrorCode.INVALID_REQUEST, "Invalid fee input");
    }

    static ApiException forbidden() {
        return new ApiException(ErrorCode.FORBIDDEN, "error.merchant.customer_scope");
    }

    static Owner owner() {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() || !(auth.getPrincipal() instanceof BobbuyAuthenticatedUser user)
                || user.id() == null) throw forbidden();
        boolean admin = auth.getAuthorities().stream().anyMatch(a -> "ROLE_PLATFORM_ADMIN".equals(a.getAuthority()));
        if (!admin && auth.getAuthorities().stream().noneMatch(a -> "ROLE_AGENT".equals(a.getAuthority()))) {
            throw forbidden();
        }
        return new Owner(user.id(), admin);
    }

    String accountKey(long merchant, UUID profile) {
        if (profile == null) throw forbidden();
        return db.query("select account_id from bb_merchant_customer_profile where merchant_id=? and id=?",
                (rs, n) -> rs.getObject(1) == null ? "" : "account:" + rs.getLong(1), merchant, profile)
                .stream().findFirst().orElseThrow(FeeRules::forbidden);
    }

    private void checkTarget(long merchant, UUID profile, String area) {
        if (profile != null) accountKey(merchant, profile);
        if (area != null) require(area.startsWith("JP-") && Boolean.TRUE.equals(db.queryForObject(
                "select count(*)=1 from bb_geographic_area where code=? and level=3", Boolean.class, area)));
    }

    @Transactional(readOnly = true)
    public Selection read(UUID profile, String area) {
        long merchant = owner().id();
        checkTarget(merchant, profile, area);
        return select(merchant, profile, area, Instant.now());
    }

    Selection select(long merchant, UUID profile, String area, Instant at) {
        var base = latest(merchant, null, area, at);
        var agreement = profile == null ? null : latest(merchant, profile, area, at);
        return new Selection(area, base, agreement,
                agreement == null || agreement.rate.mode == Mode.INHERIT ? base : agreement);
    }

    private Revision latest(long merchant, UUID profile, String area, Instant at) {
        String sql = area == null
                ? "select version,effective_at,actor_id,amount,fee_mode,percent_rate from bb_fee_service"
                : "select version,effective_at,actor_id,amount from bb_fee_freight";
        sql += " where merchant_id=? and target_key=? and effective_at<=?"
                + (area == null ? "" : " and area_code=?") + " order by version desc limit 1";
        String key = profile == null ? "BASE" : profile.toString();
        var time = java.sql.Timestamp.from(at);
        Object[] args = area == null ? new Object[]{merchant, key, time} : new Object[]{merchant, key, time, area};
        return db.query(sql, (rs, n) -> {
            Long yen = rs.getObject("amount", Long.class);
            var rate = area == null ? new Rate(Mode.valueOf(rs.getString("fee_mode")), yen, rs.getBigDecimal("percent_rate"))
                    : new Rate(yen == null ? Mode.INHERIT : Mode.FREIGHT, yen, null);
            return new Revision(rs.getLong(1), rs.getTimestamp(2).toInstant(), rs.getLong(3), rate);
        }, args).stream().findFirst().orElse(null);
    }

    @Transactional
    public Selection save(UUID profile, String area, Change change) {
        var actor = owner();
        if (profile == null && !actor.admin) throw forbidden();
        checkTarget(actor.id, profile, area);
        require(change != null && change.rate != null && change.expectedVersion != null);
        var rate = change.rate;
        rate.validate(profile == null, area != null);
        var now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        var prior = latest(actor.id, profile, area, now);
        long version = prior == null ? 0 : prior.version;
        if (version != change.expectedVersion) throw stale();
        var key = profile == null ? "BASE" : profile.toString();
        var time = java.sql.Timestamp.from(now);
        try {
            if (area == null) {
                db.update("""
                        insert into bb_fee_service(merchant_id,profile_id,target_key,version,effective_at,actor_id,
                            fee_mode,amount,percent_rate) values(?,?,?,?,?,?,?,?,?)
                        """, actor.id, profile, key, version + 1, time, actor.id, rate.mode.name(), rate.yen, rate.percent);
            } else {
                db.update("""
                        insert into bb_fee_freight(merchant_id,profile_id,target_key,version,effective_at,actor_id,
                            area_code,amount) values(?,?,?,?,?,?,?,?)
                        """, actor.id, profile, key, version + 1, time, actor.id, area, rate.yen);
            }
        } catch (DuplicateKeyException concurrentChange) {
            throw stale();
        }
        return select(actor.id, profile, area, now);
    }

    @Transactional(readOnly = true)
    public FreightSheet freight(String prefecture) {
        return freight(owner().id, prefecture);
    }

    private FreightSheet freight(long merchant, String prefecture) {
        require(prefecture != null && prefecture.matches("JP-[0-9]{2}"));
        var rows = db.query("""
                select code, version, amount from (
                    select a.code, f.version, f.amount,
                           row_number() over (partition by a.code order by f.version desc) as position_in_area
                    from bb_geographic_area a
                    left join bb_fee_freight f on f.area_code=a.code and f.merchant_id=?
                        and f.target_key='BASE' and f.effective_at<=?
                    where a.parent_code=? and a.level=3
                ) ranked where position_in_area=1 order by code
                """, (rs, n) -> new FreightRow(rs.getString("code"), rs.getLong("version"),
                        rs.getObject("amount", Long.class)), merchant, java.sql.Timestamp.from(Instant.now()), prefecture);
        require(!rows.isEmpty());
        return new FreightSheet(prefecture, rows);
    }

    @Transactional
    public FreightSheet saveFreight(FreightSheet changes) {
        var actor = owner();
        if (!actor.admin) throw forbidden();
        require(changes != null && changes.rows != null && !changes.rows.isEmpty());
        var sheet = freight(actor.id, changes.prefecture);
        require(changes.rows.size() <= sheet.rows.size());
        var current = new HashMap<String, FreightRow>();
        for (var row : sheet.rows) current.put(row.areaCode, row);
        // Consistent insert order for overlapping batches. The existing primary key also
        // guards against a concurrent single-area edit after this snapshot.
        var updates = new TreeMap<String, FreightRow>();
        for (var row : changes.rows) {
            require(row != null && row.areaCode != null && row.version != null && row.version >= 0
                    && row.yen != null && row.yen >= 0);
            var prior = current.remove(row.areaCode);
            require(prior != null);
            if (!prior.version.equals(row.version)) throw stale();
            if (!row.yen.equals(prior.yen)) updates.put(row.areaCode, row);
        }
        if (updates.isEmpty()) return sheet;
        var time = java.sql.Timestamp.from(Instant.now().truncatedTo(ChronoUnit.MICROS));
        var args = updates.values().stream().map(row -> new Object[]{
                actor.id, row.areaCode, row.version + 1, time, actor.id, row.yen
        }).toList();
        try {
            db.batchUpdate("""
                    insert into bb_fee_freight(merchant_id,target_key,area_code,version,effective_at,actor_id,amount)
                    values(?,'BASE',?,?,?,?,?)
                    """, args);
        } catch (DuplicateKeyException concurrentChange) {
            throw stale();
        }
        return freight(actor.id, changes.prefecture);
    }

    private static ApiException stale() {
        return new ApiException(ErrorCode.INVALID_STATUS, "Fee version changed, refresh before saving");
    }
}
