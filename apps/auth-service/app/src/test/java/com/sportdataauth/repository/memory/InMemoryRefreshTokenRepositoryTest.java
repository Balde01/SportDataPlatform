package com.sportdataauth.repository.memory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.sportdataauth.domain.entity.RefreshToken;
import com.sportdataauth.domain.exception.InvalidRequestException;
import com.sportdataauth.domain.exception.RefreshTokenNotConsumableException;
import com.sportdataauth.repository.RefreshTokenRepository;

public class InMemoryRefreshTokenRepositoryTest {

    private final Instant expiresAt = Instant.parse("2026-11-24T18:00:00Z");
    private final Instant createdAt = Instant.parse("2026-10-24T18:00:00Z");
    private final String tokenHash = "validTokenHash";
    private final UUID tokenId = UUID.randomUUID();
    private final UUID userId = UUID.randomUUID();

    private RefreshTokenRepository refreshTokenRepository;

    @BeforeEach
    void setUp() {
        refreshTokenRepository = new InMemoryRefreshTokenRepository();

    }

    @Test
    void shouldSaveAndFindRefreshTokenByHash() {
        RefreshToken refreshToken = createValidRefreshToken();
        refreshTokenRepository.save(refreshToken);
        RefreshToken refreshTokenFound = refreshTokenRepository.findByTokenHash(refreshToken.getTokenHash())
                .orElseThrow();
        assertEquals(tokenHash, refreshTokenFound.getTokenHash());
        assertEquals(userId, refreshTokenFound.getUserId());
        assertEquals(tokenId, refreshTokenFound.getId());
        assertEquals(createdAt, refreshTokenFound.getCreatedAt());
        assertEquals(expiresAt, refreshTokenFound.getExpiresAt());
        assertNull(refreshTokenFound.getRevokedAt());
    }

    @Test
    void shouldReturnEmptyWhenRefreshTokenIsNotFoundByHash() {
        String nonExistentHash = "hash";
        assertTrue(refreshTokenRepository.findByTokenHash(nonExistentHash).isEmpty());
    }

    @Test
    void shouldRejectDuplicateTokenId() {
        RefreshToken refreshToken = createValidRefreshToken();
        refreshTokenRepository.save(refreshToken);
        String newTokenHash = "newTokenHash";

        RefreshToken newRefreshToken = new RefreshToken(tokenId, userId, newTokenHash, expiresAt, null, createdAt);

        assertThrows(IllegalArgumentException.class, () -> refreshTokenRepository.save(newRefreshToken));

        RefreshToken refreshTokenFound = refreshTokenRepository.findByTokenHash(refreshToken.getTokenHash())
                .orElseThrow();
        assertEquals(tokenHash, refreshTokenFound.getTokenHash());
        assertTrue(refreshTokenRepository.findByTokenHash(newTokenHash).isEmpty());
    }

    @Test
    void shouldRejectDuplicateTokenHash() {
        RefreshToken refreshToken = createValidRefreshToken();
        refreshTokenRepository.save(refreshToken);
        UUID newTokenId = UUID.randomUUID();

        RefreshToken newRefreshToken = new RefreshToken(newTokenId, userId, tokenHash, expiresAt, null, createdAt);

        assertThrows(IllegalArgumentException.class, () -> refreshTokenRepository.save(newRefreshToken));

        RefreshToken refreshTokenFound = refreshTokenRepository.findByTokenHash(refreshToken.getTokenHash())
                .orElseThrow();

        assertEquals(tokenId, refreshTokenFound.getId());
    }

    @Test
    void shouldAllowMultipleRefreshTokensForSameUser() {
        RefreshToken refreshToken = createValidRefreshToken();
        refreshTokenRepository.save(refreshToken);

        UUID newTokenId = UUID.randomUUID();
        String newTokenHash = "newTokenHash";
        RefreshToken newRefreshToken = new RefreshToken(newTokenId, userId, newTokenHash, expiresAt, null, createdAt);
        refreshTokenRepository.save(newRefreshToken);

        RefreshToken refreshTokenFound = refreshTokenRepository.findByTokenHash(refreshToken.getTokenHash())
                .orElseThrow();

        RefreshToken newRefreshTokenFound = refreshTokenRepository.findByTokenHash(newRefreshToken.getTokenHash())
                .orElseThrow();

        assertEquals(userId, refreshTokenFound.getUserId());
        assertEquals(userId, newRefreshTokenFound.getUserId());

        assertEquals(tokenId, refreshTokenFound.getId());
        assertEquals(newTokenId, newRefreshTokenFound.getId());

        assertEquals(tokenHash, refreshTokenFound.getTokenHash());
        assertEquals(newTokenHash, newRefreshTokenFound.getTokenHash());
    }

    @Test
    void shouldRejectNullRefreshToken() {
        RefreshToken newRefreshToken = null;
        assertThrows(InvalidRequestException.class, () -> refreshTokenRepository.save(newRefreshToken));
    }

    @Test
    void shouldThrowWhenFindingByNullTokenHash() {
        String newTokenHash = null;
        assertThrows(InvalidRequestException.class, () -> refreshTokenRepository.findByTokenHash(newTokenHash));
    }

    @Test
    void shouldThrowWhenFindingByEmptyTokenHash() {
        String newTokenHash = "";
        assertThrows(InvalidRequestException.class, () -> refreshTokenRepository.findByTokenHash(newTokenHash));
    }

    @Test
    void shouldThrowWhenFindingByBlankTokenHash() {
        String newTokenHash = "   ";
        assertThrows(InvalidRequestException.class, () -> refreshTokenRepository.findByTokenHash(newTokenHash));
    }

    @Test
    void shouldConsumeValidRefreshToken() {
        RefreshToken refreshToken = createValidRefreshToken();
        refreshTokenRepository.save(refreshToken);

        long timeOffset = 1000L;
        Instant now = expiresAt.minusMillis(timeOffset);
        RefreshToken consumedToken = refreshTokenRepository.consumeValidByTokenHash(tokenHash, now);

        RefreshToken refreshTokenFound = refreshTokenRepository.findByTokenHash(refreshToken.getTokenHash())
                .orElseThrow();

        assertEquals(now, consumedToken.getRevokedAt());
        assertEquals(tokenHash, consumedToken.getTokenHash());
        assertEquals(userId, consumedToken.getUserId());
        assertEquals(tokenId, consumedToken.getId());
        assertEquals(createdAt, consumedToken.getCreatedAt());
        assertEquals(expiresAt, consumedToken.getExpiresAt());

        assertEquals(now, refreshTokenFound.getRevokedAt());

        assertFalse(refreshToken.isRevoked());
    }

    @Test
    void shouldRejectExpiredRefreshToken() {
        RefreshToken refreshToken = createValidRefreshToken();
        refreshTokenRepository.save(refreshToken);

        long timeOffset = 1000L;
        Instant now = expiresAt.plusMillis(timeOffset);
        assertThrows(RefreshTokenNotConsumableException.class,
                () -> refreshTokenRepository.consumeValidByTokenHash(tokenHash, now));

        RefreshToken refreshTokenFound = refreshTokenRepository.findByTokenHash(refreshToken.getTokenHash())
                .orElseThrow();

        assertNull(refreshTokenFound.getRevokedAt());
    }

    @Test
    void shouldRejectRefreshTokenWhenExpiresAtEqualsNow() {
        RefreshToken refreshToken = createValidRefreshToken();
        refreshTokenRepository.save(refreshToken);

        Instant now = expiresAt;
        assertThrows(RefreshTokenNotConsumableException.class,
                () -> refreshTokenRepository.consumeValidByTokenHash(tokenHash, now));

        RefreshToken refreshTokenFound = refreshTokenRepository.findByTokenHash(refreshToken.getTokenHash())
                .orElseThrow();

        assertNull(refreshTokenFound.getRevokedAt());
    }

    @Test
    void shouldRejectAlreadyRevokedRefreshToken() {
        UUID newTokenId = UUID.randomUUID();
        String newTokenHash = "newTokenHash";
        long timeOffset = 2000L;
        Instant revokedAt = expiresAt.minusMillis(timeOffset);
        RefreshToken newRefreshToken = new RefreshToken(newTokenId, userId, newTokenHash, expiresAt, revokedAt,
                createdAt);
        refreshTokenRepository.save(newRefreshToken);

        long timeOffset2 = 1000L;
        Instant now = expiresAt.minusMillis(timeOffset2);
        assertThrows(RefreshTokenNotConsumableException.class,
                () -> refreshTokenRepository.consumeValidByTokenHash(newTokenHash, now));

        RefreshToken refreshTokenFound = refreshTokenRepository.findByTokenHash(newTokenHash).orElseThrow();

        assertEquals(revokedAt, refreshTokenFound.getRevokedAt());
    }

    @Test
    void shouldRejectNonExistentRefreshToken() {
        String nonExistentTokenHash = "newTokenHash";

        long timeOffset = 1000L;
        Instant now = expiresAt.minusMillis(timeOffset);
        assertThrows(RefreshTokenNotConsumableException.class,
                () -> refreshTokenRepository.consumeValidByTokenHash(nonExistentTokenHash, now));
    }

    @Test
    void shouldPreventDoubleConsumption() {
        RefreshToken refreshToken = createValidRefreshToken();
        refreshTokenRepository.save(refreshToken);

        long timeOffset = 2000L;
        Instant now = expiresAt.minusMillis(timeOffset);
        RefreshToken firstConsumedToken = refreshTokenRepository.consumeValidByTokenHash(tokenHash, now);

        long timeOffset2 = 1000L;
        Instant now2 = expiresAt.minusMillis(timeOffset2);

        assertThrows(RefreshTokenNotConsumableException.class,
                () -> refreshTokenRepository.consumeValidByTokenHash(tokenHash, now2));

        assertEquals(now, firstConsumedToken.getRevokedAt());

        RefreshToken refreshTokenFound = refreshTokenRepository.findByTokenHash(tokenHash).orElseThrow();

        assertEquals(now, refreshTokenFound.getRevokedAt());
    }

    @Test
    void shouldThrowWhenConsumingByNullTokenHash() {
        RefreshToken refreshToken = createValidRefreshToken();
        refreshTokenRepository.save(refreshToken);
        long timeOffset = 2000L;
        Instant now = expiresAt.minusMillis(timeOffset);

        assertThrows(InvalidRequestException.class, () -> refreshTokenRepository.consumeValidByTokenHash(null, now));
    }

    @Test
    void shouldThrowWhenConsumingByEmptyTokenHash() {
        RefreshToken refreshToken = createValidRefreshToken();
        refreshTokenRepository.save(refreshToken);
        long timeOffset = 2000L;
        Instant now = expiresAt.minusMillis(timeOffset);

        assertThrows(InvalidRequestException.class, () -> refreshTokenRepository.consumeValidByTokenHash("", now));
    }

    @Test
    void shouldThrowWhenConsumingByBlankTokenHash() {
        RefreshToken refreshToken = createValidRefreshToken();
        refreshTokenRepository.save(refreshToken);
        long timeOffset = 2000L;
        Instant now = expiresAt.minusMillis(timeOffset);

        assertThrows(InvalidRequestException.class, () -> refreshTokenRepository.consumeValidByTokenHash("   ", now));
    }

    @Test
    void shouldThrowWhenConsumingWithNullNow() {
        RefreshToken refreshToken = createValidRefreshToken();
        refreshTokenRepository.save(refreshToken);

        assertThrows(InvalidRequestException.class,
                () -> refreshTokenRepository.consumeValidByTokenHash(tokenHash, null));
    }

    @Test
    void shouldRevokeRefreshTokenByHash() {
        RefreshToken refreshToken = createValidRefreshToken();
        refreshTokenRepository.save(refreshToken);

        long timeOffset = 1000L;
        Instant now = expiresAt.minusMillis(timeOffset);
        RefreshToken revokedToken = refreshTokenRepository.revokeByTokenHash(tokenHash, now).orElseThrow();

        RefreshToken refreshTokenFound = refreshTokenRepository.findByTokenHash(refreshToken.getTokenHash())
                .orElseThrow();

        assertEquals(now, revokedToken.getRevokedAt());
        assertEquals(tokenHash, revokedToken.getTokenHash());
        assertEquals(userId, revokedToken.getUserId());
        assertEquals(tokenId, revokedToken.getId());
        assertEquals(createdAt, revokedToken.getCreatedAt());
        assertEquals(expiresAt, revokedToken.getExpiresAt());
        assertFalse(refreshToken.isRevoked());

        assertEquals(now, refreshTokenFound.getRevokedAt());
    }

    @Test
    void shouldRevokeExpiredRefreshTokenByHash() {
        RefreshToken refreshToken = createValidRefreshToken();
        refreshTokenRepository.save(refreshToken);

        long timeOffset = 1000L;
        // Simulate that the token has expired by setting now after expiresAt
        Instant now = expiresAt.plusMillis(timeOffset);
        refreshTokenRepository.revokeByTokenHash(tokenHash, now).orElseThrow();

        RefreshToken refreshTokenFound = refreshTokenRepository.findByTokenHash(refreshToken.getTokenHash())
                .orElseThrow();

        assertFalse(refreshToken.isRevoked());
        assertEquals(now, refreshTokenFound.getRevokedAt());
    }

    @Test
    void shouldReturnEmptyWhenRevokingAlreadyRevokedTokenByHash() {
        long timeOffset = 2000L;
        Instant revokedAt = expiresAt.minusMillis(timeOffset);
        RefreshToken refreshToken = new RefreshToken(tokenId, userId, tokenHash, expiresAt, revokedAt, createdAt);
        refreshTokenRepository.save(refreshToken);

        long timeOffset2 = 1000L;
        Instant now = expiresAt.minusMillis(timeOffset2);
        assertTrue(refreshTokenRepository.revokeByTokenHash(tokenHash, now).isEmpty());

        RefreshToken refreshTokenFound = refreshTokenRepository.findByTokenHash(refreshToken.getTokenHash())
                .orElseThrow();

        assertEquals(revokedAt, refreshTokenFound.getRevokedAt());
    }

    @Test
    void shouldReturnEmptyWhenRevokingNonExistentTokenByHash() {
        String nonExistentTokenHash = "nonExistentTokenHash";

        long timeOffset = 1000L;
        Instant now = expiresAt.minusMillis(timeOffset);
        assertTrue(refreshTokenRepository.revokeByTokenHash(nonExistentTokenHash, now).isEmpty());
    }

    @Test
    void shouldThrowWhenRevokingByNullTokenHash() {
        RefreshToken refreshToken = createValidRefreshToken();
        refreshTokenRepository.save(refreshToken);
        long timeOffset = 2000L;
        Instant now = expiresAt.minusMillis(timeOffset);

        assertThrows(InvalidRequestException.class, () -> refreshTokenRepository.revokeByTokenHash(null, now));
    }

    @Test
    void shouldThrowWhenRevokingByEmptyTokenHash() {
        RefreshToken refreshToken = createValidRefreshToken();
        refreshTokenRepository.save(refreshToken);
        long timeOffset = 2000L;
        Instant now = expiresAt.minusMillis(timeOffset);

        assertThrows(InvalidRequestException.class, () -> refreshTokenRepository.revokeByTokenHash("", now));
    }

    @Test
    void shouldThrowWhenRevokingByBlankTokenHash() {
        RefreshToken refreshToken = createValidRefreshToken();
        refreshTokenRepository.save(refreshToken);
        long timeOffset = 2000L;
        Instant now = expiresAt.minusMillis(timeOffset);

        assertThrows(InvalidRequestException.class, () -> refreshTokenRepository.revokeByTokenHash("   ", now));
    }

    @Test
    void shouldThrowWhenRevokingByHashWithNullNow() {
        RefreshToken refreshToken = createValidRefreshToken();
        refreshTokenRepository.save(refreshToken);

        assertThrows(InvalidRequestException.class, () -> refreshTokenRepository.revokeByTokenHash(tokenHash, null));
    }

    @Test
    void shouldRevokeRefreshTokenById() {
        RefreshToken refreshToken = createValidRefreshToken();
        refreshTokenRepository.save(refreshToken);

        long timeOffset = 1000L;
        Instant now = expiresAt.minusMillis(timeOffset);
        RefreshToken revokedToken = refreshTokenRepository.revokeById(tokenId, now).orElseThrow();

        RefreshToken refreshTokenFound = refreshTokenRepository.findByTokenHash(refreshToken.getTokenHash())
                .orElseThrow();

        assertEquals(now, revokedToken.getRevokedAt());
        assertEquals(tokenHash, revokedToken.getTokenHash());
        assertEquals(userId, revokedToken.getUserId());
        assertEquals(tokenId, revokedToken.getId());
        assertEquals(createdAt, revokedToken.getCreatedAt());
        assertEquals(expiresAt, revokedToken.getExpiresAt());
        assertFalse(refreshToken.isRevoked());

        assertEquals(now, refreshTokenFound.getRevokedAt());
    }

    @Test
    void shouldRevokeExpiredRefreshTokenById() {
        RefreshToken refreshToken = createValidRefreshToken();
        refreshTokenRepository.save(refreshToken);

        long timeOffset = 1000L;
        // Simulate that the token has expired by setting now after expiresAt
        Instant now = expiresAt.plusMillis(timeOffset);
        refreshTokenRepository.revokeById(tokenId, now).orElseThrow();

        RefreshToken refreshTokenFound = refreshTokenRepository.findByTokenHash(refreshToken.getTokenHash())
                .orElseThrow();

        assertFalse(refreshToken.isRevoked());
        assertEquals(now, refreshTokenFound.getRevokedAt());
    }

    @Test
    void shouldReturnEmptyWhenRevokingAlreadyRevokedTokenById() {
        long timeOffset = 2000L;
        Instant revokedAt = expiresAt.minusMillis(timeOffset);
        RefreshToken refreshToken = new RefreshToken(tokenId, userId, tokenHash, expiresAt, revokedAt, createdAt);
        refreshTokenRepository.save(refreshToken);

        long timeOffset2 = 1000L;
        Instant now = expiresAt.minusMillis(timeOffset2);
        assertTrue(refreshTokenRepository.revokeById(tokenId, now).isEmpty());

        RefreshToken refreshTokenFound = refreshTokenRepository.findByTokenHash(refreshToken.getTokenHash())
                .orElseThrow();

        assertEquals(revokedAt, refreshTokenFound.getRevokedAt());
    }

    @Test
    void shouldReturnEmptyWhenRevokingNonExistentTokenById() {
        UUID nonExistentTokenId = UUID.randomUUID();

        long timeOffset = 1000L;
        Instant now = expiresAt.minusMillis(timeOffset);
        assertTrue(refreshTokenRepository.revokeById(nonExistentTokenId, now).isEmpty());
    }

    @Test
    void shouldThrowWhenRevokingByNullTokenId() {
        long timeOffset = 1000L;
        Instant now = expiresAt.minusMillis(timeOffset);
        assertThrows(InvalidRequestException.class, () -> refreshTokenRepository.revokeById(null, now));
    }

    @Test
    void shouldThrowWhenRevokingByIdWithNullNow() {
        RefreshToken refreshToken = createValidRefreshToken();
        refreshTokenRepository.save(refreshToken);
        assertThrows(InvalidRequestException.class, () -> refreshTokenRepository.revokeById(tokenId, null));
    }

    @Test
    void shouldRevokeAllRefreshTokensByUserId() {
        UUID tokenId1 = UUID.randomUUID();
        String newTokenHash1 = "newTokenHash";
        RefreshToken refreshToken1 = new RefreshToken(tokenId1, userId, newTokenHash1, expiresAt, null, createdAt);
        refreshTokenRepository.save(refreshToken1);

        UUID tokenId2 = UUID.randomUUID();
        String newTokenHash2 = "newTokenHash2";
        RefreshToken refreshToken2 = new RefreshToken(tokenId2, userId, newTokenHash2, expiresAt, null, createdAt);
        refreshTokenRepository.save(refreshToken2);

        UUID tokenId3 = UUID.randomUUID();
        String newTokenHash3 = "newTokenHash3";
        RefreshToken refreshToken3 = new RefreshToken(tokenId3, userId, newTokenHash3, expiresAt, null, createdAt);
        refreshTokenRepository.save(refreshToken3);

        long timeOffset = 1000L;
        Instant now = expiresAt.minusMillis(timeOffset);
        int revokedCount = refreshTokenRepository.revokeAllByUserId(userId, now);

        assertEquals(now, refreshTokenRepository.findByTokenHash(newTokenHash1).orElseThrow().getRevokedAt());
        assertEquals(now, refreshTokenRepository.findByTokenHash(newTokenHash2).orElseThrow().getRevokedAt());
        assertEquals(now, refreshTokenRepository.findByTokenHash(newTokenHash3).orElseThrow().getRevokedAt());
        assertEquals(3, revokedCount);

        // Ensure that the original refresh tokens are not marked as revoked in the test
        // context
        assertFalse(refreshToken1.isRevoked());
        assertFalse(refreshToken2.isRevoked());
        assertFalse(refreshToken3.isRevoked());
    }

    @Test
    void shouldNotRevokeRefreshTokensBelongingToAnotherUser() {
        UUID anotherUserId = UUID.randomUUID();

        UUID tokenId1 = UUID.randomUUID();
        String newTokenHash1 = "newTokenHash";
        RefreshToken refreshToken1 = new RefreshToken(tokenId1, userId, newTokenHash1, expiresAt, null, createdAt);
        refreshTokenRepository.save(refreshToken1);
        UUID tokenId2 = UUID.randomUUID();
        String newTokenHash2 = "newTokenHash2";
        RefreshToken refreshToken2 = new RefreshToken(tokenId2, userId, newTokenHash2, expiresAt, null, createdAt);
        refreshTokenRepository.save(refreshToken2);

        UUID tokenId3 = UUID.randomUUID();
        String newTokenHash3 = "newTokenHash3";
        RefreshToken refreshToken3 = new RefreshToken(tokenId3, anotherUserId, newTokenHash3, expiresAt, null,
                createdAt);
        refreshTokenRepository.save(refreshToken3);
        UUID tokenId4 = UUID.randomUUID();
        String newTokenHash4 = "newTokenHash4";
        RefreshToken refreshToken4 = new RefreshToken(tokenId4, anotherUserId, newTokenHash4, expiresAt, null,
                createdAt);
        refreshTokenRepository.save(refreshToken4);

        long timeOffset = 1000L;
        Instant now = expiresAt.minusMillis(timeOffset);
        int revokedCount = refreshTokenRepository.revokeAllByUserId(userId, now);

        assertEquals(now, refreshTokenRepository.findByTokenHash(newTokenHash1).orElseThrow().getRevokedAt());
        assertEquals(now, refreshTokenRepository.findByTokenHash(newTokenHash2).orElseThrow().getRevokedAt());
        assertNull(refreshTokenRepository.findByTokenHash(newTokenHash3).orElseThrow().getRevokedAt());
        assertNull(refreshTokenRepository.findByTokenHash(newTokenHash4).orElseThrow().getRevokedAt());
        assertEquals(2, revokedCount);

    }

    @Test
    void shouldIgnoreAlreadyRevokedTokensWhenRevokingAllByUserId() {
        UUID tokenId1 = UUID.randomUUID();
        String newTokenHash1 = "newTokenHash";
        long timeOffset = 2000L;
        Instant revokedAt = expiresAt.minusMillis(timeOffset);
        RefreshToken refreshToken1 = new RefreshToken(tokenId1, userId, newTokenHash1, expiresAt, revokedAt, createdAt);
        refreshTokenRepository.save(refreshToken1);

        UUID tokenId2 = UUID.randomUUID();
        String newTokenHash2 = "newTokenHash2";
        RefreshToken refreshToken2 = new RefreshToken(tokenId2, userId, newTokenHash2, expiresAt, null, createdAt);
        refreshTokenRepository.save(refreshToken2);

        long timeOffset2 = 1000L;
        Instant now = expiresAt.minusMillis(timeOffset2);
        int revokedCount = refreshTokenRepository.revokeAllByUserId(userId, now);

        assertEquals(revokedAt, refreshTokenRepository.findByTokenHash(newTokenHash1).orElseThrow().getRevokedAt());
        assertEquals(now, refreshTokenRepository.findByTokenHash(newTokenHash2).orElseThrow().getRevokedAt());
        assertEquals(1, revokedCount);
    }

    @Test
    void shouldRevokeExpiredRefreshTokensWhenRevokingAllByUserId() {
        UUID tokenId1 = UUID.randomUUID();
        String newTokenHash1 = "newTokenHash";
        RefreshToken refreshToken1 = new RefreshToken(tokenId1, userId, newTokenHash1, expiresAt, null, createdAt);
        refreshTokenRepository.save(refreshToken1);

        UUID tokenId2 = UUID.randomUUID();
        String newTokenHash2 = "newTokenHash2";
        long timeOffset2 = 5000L;
        Instant expiresAt2 = expiresAt.plusMillis(timeOffset2); // Set the second token's expiration after the first
                                                                // token's expiration
        RefreshToken refreshToken2 = new RefreshToken(tokenId2, userId, newTokenHash2, expiresAt2, null, createdAt);
        refreshTokenRepository.save(refreshToken2);

        long timeOffset3 = 1000L;
        Instant now = expiresAt.plusMillis(timeOffset3); // Simulate that the token1 has expired by setting now after
                                                         // expiresAt and token2 is still valid
        int revokedCount = refreshTokenRepository.revokeAllByUserId(userId, now);

        assertEquals(now, refreshTokenRepository.findByTokenHash(newTokenHash1).orElseThrow().getRevokedAt());
        assertEquals(now, refreshTokenRepository.findByTokenHash(newTokenHash2).orElseThrow().getRevokedAt());
        assertEquals(2, revokedCount);
    }

    @Test
    void shouldReturnZeroWhenUserHasNoRefreshTokens() {
        RefreshToken refreshToken = createValidRefreshToken();
        refreshTokenRepository.save(refreshToken);

        UUID anotherUserId = UUID.randomUUID();

        long timeOffset = 1000L;
        Instant now = expiresAt.minusMillis(timeOffset);
        int revokedCount = refreshTokenRepository.revokeAllByUserId(anotherUserId, now);

        assertEquals(0, revokedCount);
        assertNull(refreshTokenRepository.findByTokenHash(tokenHash).orElseThrow().getRevokedAt());
    }

    @Test
    void shouldPreventDoubleRevocationOfAllRefreshTokensByUserId() {
        UUID tokenId1 = UUID.randomUUID();
        String newTokenHash1 = "newTokenHash";
        RefreshToken refreshToken1 = new RefreshToken(tokenId1, userId, newTokenHash1, expiresAt, null, createdAt);
        refreshTokenRepository.save(refreshToken1);
        UUID tokenId2 = UUID.randomUUID();
        String newTokenHash2 = "newTokenHash2";
        RefreshToken refreshToken2 = new RefreshToken(tokenId2, userId, newTokenHash2, expiresAt, null, createdAt);
        refreshTokenRepository.save(refreshToken2);

        long timeOffset = 1000L;
        Instant now = expiresAt.minusMillis(timeOffset);
        int revokedCount1 = refreshTokenRepository.revokeAllByUserId(userId, now);

        Instant now2 = now.plusMillis(500L);
        int revokedCount2 = refreshTokenRepository.revokeAllByUserId(userId, now2);

        assertEquals(now, refreshTokenRepository.findByTokenHash(newTokenHash1).orElseThrow().getRevokedAt());
        assertEquals(now, refreshTokenRepository.findByTokenHash(newTokenHash2).orElseThrow().getRevokedAt());
        assertEquals(2, revokedCount1);
        assertEquals(0, revokedCount2);
    }

    @Test
    void shouldThrowWhenRevokingAllByNullUserId() {
        long timeOffset = 1000L;
        Instant now = expiresAt.minusMillis(timeOffset);
        assertThrows(InvalidRequestException.class, () -> refreshTokenRepository.revokeAllByUserId(null, now));
    }

    @Test
    void shouldThrowWhenRevokingAllByUserIdWithNullNow() {
        RefreshToken refreshToken = createValidRefreshToken();
        refreshTokenRepository.save(refreshToken);
        assertThrows(InvalidRequestException.class, () -> refreshTokenRepository.revokeAllByUserId(userId, null));
    }

    @Test
    void shouldNotPartiallyRevokeRefreshTokensWhenRevocationFails() {
        RefreshToken refreshToken = createValidRefreshToken();
        refreshTokenRepository.save(refreshToken);

        UUID tokenId1 = UUID.randomUUID();
        String newTokenHash1 = "newTokenHash";
        Instant createdAt2 = createdAt.plusMillis(2000);
        RefreshToken refreshToken1 = new RefreshToken(tokenId1, userId, newTokenHash1, expiresAt, null, createdAt2);
        refreshTokenRepository.save(refreshToken1);

        long timeOffset = 1000L;
        Instant now = createdAt.plusMillis(timeOffset);

        assertThrows(IllegalArgumentException.class, () -> refreshTokenRepository.revokeAllByUserId(userId, now));
        assertNull(refreshTokenRepository.findByTokenHash(tokenHash).orElseThrow().getRevokedAt());
        assertNull(refreshTokenRepository.findByTokenHash(newTokenHash1).orElseThrow().getRevokedAt());
    }

    @Test
    void shouldAllowOnlyOneConcurrentConsumption() {
        RefreshToken refreshToken = createValidRefreshToken();
        refreshTokenRepository.save(refreshToken);
        Instant now = expiresAt.minusMillis(1000L);

        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch startLatch = new CountDownLatch(1);

        int successCount = 0;
        int failureCount = 0;
        RefreshToken consumedToken = null;
        try {

            Future<RefreshToken> future1 = executor.submit(() -> {
                startLatch.await();
                return refreshTokenRepository.consumeValidByTokenHash(tokenHash, now);
            });

            Future<RefreshToken> future2 = executor.submit(() -> {
                startLatch.await();
                return refreshTokenRepository.consumeValidByTokenHash(tokenHash, now);
            });

            startLatch.countDown();

            for (Future<RefreshToken> future : List.of(future1, future2)) {
                try {
                    consumedToken = future.get(5, TimeUnit.SECONDS);
                    successCount += 1;
                } catch (ExecutionException e) {
                    assertInstanceOf(RefreshTokenNotConsumableException.class, e.getCause());
                    failureCount += 1;
                }
            }

        }

        catch (TimeoutException e) {
            fail("The task did not complete within the timeout", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            fail("The test thread was interrupted", e);
        } finally {
            executor.shutdownNow();
        }

        assertEquals(1, successCount);
        assertEquals(1, failureCount);
        assertTrue(consumedToken.isRevoked());
        assertEquals(now, consumedToken.getRevokedAt());
        assertEquals(tokenHash, consumedToken.getTokenHash());
        assertEquals(userId, consumedToken.getUserId());
        assertEquals(tokenId, consumedToken.getId());
        assertEquals(createdAt, consumedToken.getCreatedAt());
        assertEquals(expiresAt, consumedToken.getExpiresAt());

        RefreshToken refreshTokenFound = refreshTokenRepository.findByTokenHash(tokenHash).orElseThrow();
        assertEquals(now, refreshTokenFound.getRevokedAt());
    }

    private RefreshToken createValidRefreshToken() {
        return new RefreshToken(tokenId, userId, tokenHash, expiresAt, null, // not revoked
                createdAt);
    }

}
