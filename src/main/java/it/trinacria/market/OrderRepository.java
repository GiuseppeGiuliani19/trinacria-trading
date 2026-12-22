package it.trinacria.market;

import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface OrderRepository extends JpaRepository<TradeOrder, Long> {
    Optional<TradeOrder> findByUserIdAndClientId(long userId, String clientId);

    Optional<TradeOrder> findByIdAndUserId(long id, long userId);

    List<TradeOrder> findByMarketAndStatus(Market market, TradeOrder.Status status);

    List<TradeOrder> findByUserIdAndStatusOrderByIdDesc(long userId, TradeOrder.Status status);

    List<TradeOrder> findByAgentIdAndStatus(long agentId, TradeOrder.Status status);

    long countByUserIdAndStatus(long userId, TradeOrder.Status status);

    Page<TradeOrder> findByUserIdOrderByIdDesc(long userId, Pageable page);
}
