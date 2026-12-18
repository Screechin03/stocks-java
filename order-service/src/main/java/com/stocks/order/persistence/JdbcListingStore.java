package com.stocks.order.persistence;

import com.stocks.order.domain.Instrument;
import com.stocks.order.service.ListingStore;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

/** Plain SQL instead of JPA: one small table, two statements, nothing for an ORM to help with. */
@Repository
class JdbcListingStore implements ListingStore {

    private final JdbcClient jdbc;
    private final Clock clock;

    JdbcListingStore(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Override
    public List<Instrument> all() {
        return jdbc.sql("select symbol, name, source, lower_paise, upper_paise from listings order by created_at")
                .query((rs, n) -> new Instrument(rs.getString(1), rs.getString(2), rs.getString(3), rs.getLong(4), rs.getLong(5)))
                .list();
    }

    @Override
    public boolean save(Instrument i) {
        // MySQL counts only rows that really CHANGED, so "0 rows" doesn't tell us whether the row exists. Ask.
        boolean known = jdbc.sql("select count(*) from listings where symbol = ? and source = ?")
                .params(i.symbol(), i.source()).query(Integer.class).single() == 1;
        if (known) {
            jdbc.sql("update listings set name = ?, lower_paise = ?, upper_paise = ? where symbol = ?")
                    .params(i.name(), i.lower(), i.upper(), i.symbol()).update();
            return true;
        }
        try {
            jdbc.sql("insert into listings (symbol, name, source, lower_paise, upper_paise, created_at) values (?, ?, ?, ?, ?, ?)")
                    .params(i.symbol(), i.name(), i.source(), i.lower(), i.upper(),
                            LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC)).update();
            return true;
        } catch (DuplicateKeyException taken) { // the database decides, also when two people add it at the same moment
            return false;
        }
    }
}
