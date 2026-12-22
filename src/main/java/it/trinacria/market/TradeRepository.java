package it.trinacria.market;

import java.time.Instant;
import java.util.List;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface TradeRepository extends JpaRepository<Trade, Long> {
    List<Trade> findTop50ByMarketOrderByIdDesc(Market market);

    List<Trade> findByMarketAndExecutedAtGreaterThanEqualOrderById(Market market, Instant since);

    @Query("select t from Trade t where t.buyerId = :userId or t.sellerId = :userId order by t.id desc")
    Page<Trade> ofUser(long userId, Pageable page);
}
