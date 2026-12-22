package ledger.persistence;
import java.util.UUID;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.time.Instant;
import java.util.List;
import ledger.TransactionType;

public interface TransactionRepository extends JpaRepository<TransactionEntity, UUID> {
    Optional<TransactionEntity> findByIdempotencyKey(String idempotencyKey);
    Optional<TransactionEntity> findByReversesIdAndType(UUID reversesId, TransactionType type);

    @Query("select coalesce(sum(e.amount), 0) "
            + "from TransactionEntity t "
            + "join t.entries e "
            + "where e.accountId = :accountId "
            + "and t.effectiveAt <= :asOf")
    long sumAmountForAccount(@Param("accountId") UUID accountId, @Param("asOf") Instant asOf);

    @Query("select distinct t "
            + "from TransactionEntity t "
            + "join t.entries e "
            + "where e.accountId = :accountId "
            + "and t.effectiveAt > :from "
            + "and t.effectiveAt < :to "
            + "order by t.effectiveAt")
    List<TransactionEntity> findWithEntriesForAccountBetween(
            @Param("accountId") UUID accountId, @Param("from") Instant from, @Param("to") Instant to);
}