package it.trinacria.account;

import java.math.BigDecimal;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface LedgerRepository extends JpaRepository<LedgerEntry, Long> {
    Page<LedgerEntry> findByUserIdOrderByIdDesc(long userId, Pageable page);

    @Query("select coalesce(sum(e.amount), 0) from LedgerEntry e where e.userId = :userId and e.kind = 'DEPOSIT' and e.asset = 'EUR'")
    BigDecimal depositedEuro(long userId);
}
