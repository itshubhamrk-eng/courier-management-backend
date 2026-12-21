package com.courier.modules.finance.application;

import com.courier.CourierApplication;
import com.courier.modules.finance.application.command.BookingDebitCommand;
import com.courier.modules.finance.application.command.CommissionCreditCommand;
import com.courier.modules.finance.application.command.ShipmentReversalCommand;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.Roles;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.IntConsumer;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Simultaneous postings to one wallet must queue on its row lock and all land, exactly once each.
 *
 * <p>An "IT", so {@code mvn test} skips it: it needs a real MySQL holding at least one active wallet
 * of a non-hub branch. It borrows that wallet and puts it back as it was. Run explicitly:
 * <pre>
 * SPRING_PROFILES_ACTIVE=local DB_PORT=... mvn -Dtest=WalletConcurrencyIT test
 * </pre>
 */
@SpringBootTest(classes = CourierApplication.class)
class WalletConcurrencyIT {

    private static final int THREADS = 8;
    private static final BigDecimal START = new BigDecimal("1000.0000");
    private static final BigDecimal AMOUNT = new BigDecimal("20.2500");

    @Autowired private WalletService walletService;
    @Autowired private JdbcTemplate jdbc;

    private final String ref = "WCIT-" + UUID.randomUUID().toString().substring(0, 8) + "-";
    private byte[] walletId;
    private UUID companyId;
    private UUID branchId;
    private BigDecimal originalBalance;

    @BeforeEach
    void borrowWallet() {
        Map<String, Object> row = jdbc.queryForMap("SELECT w.id, w.company_id, w.branch_id, w.available_balance "
                + "FROM wallets w JOIN branches b ON b.id = w.branch_id WHERE w.status = 'ACTIVE' AND w.deleted = false "
                + "AND b.deleted = false AND b.branch_type <> 'HUB' LIMIT 1");
        walletId = (byte[]) row.get("id");
        companyId = uuid((byte[]) row.get("company_id"));
        branchId = uuid((byte[]) row.get("branch_id"));
        originalBalance = (BigDecimal) row.get("available_balance");
        jdbc.update("UPDATE wallets SET available_balance = ? WHERE id = ?", START, walletId);
    }

    @AfterEach
    void returnWallet() {
        jdbc.update("DELETE FROM wallet_transactions WHERE wallet_id = ? AND reference_id LIKE ?", walletId, ref + "%");
        jdbc.update("UPDATE wallets SET available_balance = ? WHERE id = ?", originalBalance, walletId);
    }

    @Test
    void simultaneousCommissionCreditsAllLandOnce() throws Exception {
        assertThat(together(this::credit)).isEmpty();

        assertThat(balance()).isEqualByComparingTo(START.add(AMOUNT.multiply(BigDecimal.valueOf(THREADS))));
        assertThat(entries()).isEqualTo(THREADS);
        assertLedgerIsAnUnbrokenChain();
    }

    @Test
    void simultaneousCreditsAndDebitsAllLandOnce() throws Exception {
        assertThat(together(i -> {
            if (i % 2 == 0) {
                credit(i);
            } else {
                walletService.debitForBooking(new BookingDebitCommand(
                        branchId, AMOUNT, ref + i, "test"));
            }
        })).isEmpty();

        assertThat(balance()).isEqualByComparingTo(START);
        assertThat(entries()).isEqualTo(THREADS);
        assertLedgerIsAnUnbrokenChain();
    }

    @Test
    void simultaneousReversalsAllLandOnce() throws Exception {
        asAdmin(() -> {
            for (int i = 0; i < THREADS; i++) {
                credit(i);
            }
        });

        // reverseForShipment logs a failed reversal instead of throwing, so the balance is what tells.
        assertThat(together(i -> walletService.reverseForShipment(new ShipmentReversalCommand(ref + i, "test")))).isEmpty();

        assertThat(balance()).isEqualByComparingTo(START);
        assertThat(entries()).isEqualTo(2L * THREADS);
        assertLedgerIsAnUnbrokenChain();
    }

    private void credit(int i) {
        walletService.creditCommission(new CommissionCreditCommand(branchId, AMOUNT, ref + i, "test"));
    }

    /** Runs {@code work} on every thread at once and returns whatever failed. */
    private List<Throwable> together(IntConsumer work) throws Exception {
        Queue<Throwable> failures = new ConcurrentLinkedQueue<>();
        ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        CountDownLatch ready = new CountDownLatch(THREADS);
        CountDownLatch go = new CountDownLatch(1);
        for (int t = 0; t < THREADS; t++) {
            int i = t;
            pool.submit(() -> {
                try {
                    ready.countDown();
                    go.await(10, TimeUnit.SECONDS);
                    asAdmin(() -> work.accept(i));
                } catch (Throwable e) {
                    failures.add(e);
                }
            });
        }
        assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
        go.countDown();
        pool.shutdown();
        assertThat(pool.awaitTermination(60, TimeUnit.SECONDS)).isTrue();
        return List.copyOf(failures);
    }

    private void asAdmin(Runnable work) {
        AuthenticatedUser admin = new AuthenticatedUser(UUID.randomUUID(), companyId, "wcit@test.local",
                Set.of(Roles.COMPANY_ADMIN), "jti");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(admin, null, admin.authorities()));
        CompanyContext.setCompanyId(companyId);
        try {
            work.run();
        } finally {
            CompanyContext.clear();
            SecurityContextHolder.clearContext();
        }
    }

    /** Each entry must start from a balance another one ended on: no posting overwrote another. */
    private void assertLedgerIsAnUnbrokenChain() {
        List<BigDecimal> before = jdbc.queryForList("SELECT balance_before FROM wallet_transactions "
                + "WHERE wallet_id = ? AND reference_id LIKE ?", BigDecimal.class, walletId, ref + "%");
        List<BigDecimal> after = jdbc.queryForList("SELECT balance_after FROM wallet_transactions "
                + "WHERE wallet_id = ? AND reference_id LIKE ?", BigDecimal.class, walletId, ref + "%");
        before.add(balance());
        after.add(START);
        assertThat(before).containsExactlyInAnyOrderElementsOf(after);
    }

    private BigDecimal balance() {
        return jdbc.queryForObject("SELECT available_balance FROM wallets WHERE id = ?", BigDecimal.class, walletId);
    }

    private long entries() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM wallet_transactions WHERE wallet_id = ? AND reference_id LIKE ?",
                Long.class, walletId, ref + "%");
    }

    private static UUID uuid(byte[] bytes) {
        ByteBuffer b = ByteBuffer.wrap(bytes);
        return new UUID(b.getLong(), b.getLong());
    }
}
