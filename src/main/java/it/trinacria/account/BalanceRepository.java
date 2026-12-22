package it.trinacria.account;

import it.trinacria.market.Asset;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface BalanceRepository extends JpaRepository<Balance, Long> {
    Optional<Balance> findByUserIdAndAsset(long userId, Asset asset);

    List<Balance> findByUserId(long userId);
}
