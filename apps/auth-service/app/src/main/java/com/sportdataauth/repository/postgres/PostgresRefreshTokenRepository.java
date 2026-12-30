package com.sportdataauth.repository.postgres;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.postgresql.util.PSQLException;

import com.sportdataauth.domain.entity.RefreshToken;
import com.sportdataauth.domain.exception.InvalidRequestException;
import com.sportdataauth.domain.exception.RefreshTokenNotConsumableException;
import com.sportdataauth.repository.RefreshTokenRepository;
import com.sportdataauth.util.TransactionRunner;

public class PostgresRefreshTokenRepository implements RefreshTokenRepository {
    private final TransactionRunner tx;

    public PostgresRefreshTokenRepository(TransactionRunner tx) {
        this.tx = tx;
    }

    private static final String SQL_INSERT = """
                INSERT INTO refresh_tokens (id, user_id, token_hash, expires_at, revoked_at, created_at)
                VALUES (?, ?, ?, ?, ?, ?)
            """;
    private static final String SQL_FIND_BY_TOKEN_HASH = """
                SELECT id, user_id, token_hash, expires_at, revoked_at, created_at
                FROM refresh_tokens
                WHERE token_hash = ?
            """;
    private static final String SQL_CONSUME_VALID_BY_TOKEN_HASH = """
                UPDATE refresh_tokens
                SET revoked_at = ?
                WHERE token_hash = ? AND revoked_at IS NULL AND expires_at > ?
                RETURNING id, user_id, token_hash, expires_at, revoked_at, created_at
            """;
    private static final String SQL_REVOKE_BY_TOKEN_HASH = """
                UPDATE refresh_tokens
                SET revoked_at = ?
                WHERE token_hash = ? AND revoked_at IS NULL
                RETURNING id, user_id, token_hash, expires_at, revoked_at, created_at
            """;
    private static final String SQL_REVOKE_BY_ID = """
                UPDATE refresh_tokens
                SET revoked_at = ?
                WHERE id = ? AND revoked_at IS NULL
                RETURNING id, user_id, token_hash, expires_at, revoked_at, created_at
            """;
    private static final String SQL_REVOKE_ALL_BY_USER_ID = """
                UPDATE refresh_tokens
                SET revoked_at = ?
                WHERE user_id = ? AND revoked_at IS NULL
            """;

    @Override
    public void save(RefreshToken refreshToken) {
        if (refreshToken == null) {
            throw InvalidRequestException.nullValue("refreshToken");
        }
        withConnection(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(SQL_INSERT)) {
                ps.setObject(1, refreshToken.getId());
                ps.setObject(2, refreshToken.getUserId());
                ps.setString(3, refreshToken.getTokenHash());
                ps.setTimestamp(4, Timestamp.from(refreshToken.getExpiresAt()));

                Instant revokedAt = refreshToken.getRevokedAt();
                if (revokedAt == null) {
                    ps.setNull(5, Types.TIMESTAMP_WITH_TIMEZONE);
                } else {
                    ps.setTimestamp(5, Timestamp.from(revokedAt));
                }

                ps.setTimestamp(6, Timestamp.from(refreshToken.getCreatedAt()));

                ps.executeUpdate();
            } catch (SQLException e) {
                // Postgres unique violation SQLSTATE = 23505
                if ("23505".equals(e.getSQLState())) {
                    throw new IllegalArgumentException("REFRESH_TOKEN_ALREADY_EXISTS", e);
                }
                throw e;
            }
            return null;
        });
    }

    @Override
    public Optional<RefreshToken> findByTokenHash(String tokenHash) {
        if (tokenHash == null) {
            throw InvalidRequestException.nullValue("tokenHash");
        }

        if (tokenHash.isBlank()) {
            throw InvalidRequestException.invalidValue("tokenHash");
        }

        return withConnection(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(SQL_FIND_BY_TOKEN_HASH)) {
                ps.setString(1, tokenHash);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        return Optional.of(mapResultSetToRefreshToken(rs));
                    }
                }

            }
            return Optional.empty();
        });
    }

    @Override
    public RefreshToken consumeValidByTokenHash(String tokenHash, Instant now) {
        if (tokenHash == null) {
            throw InvalidRequestException.nullValue("tokenHash");
        }
        if (tokenHash.isBlank()) {
            throw InvalidRequestException.invalidValue("tokenHash");
        }
        if (now == null) {
            throw InvalidRequestException.nullValue("now");
        }
        return tx.runInTransaction(() -> {
            Connection conn = JdbcTransactionContext.requireCurrent();
            try (var stmt = conn.prepareStatement(SQL_CONSUME_VALID_BY_TOKEN_HASH)) {
                stmt.setTimestamp(1, Timestamp.from(now));
                stmt.setString(2, tokenHash);
                stmt.setTimestamp(3, Timestamp.from(now));
                try (ResultSet rs = stmt.executeQuery()) {
                    if (rs.next()) {
                        return mapResultSetToRefreshToken(rs);
                    }
                    throw new RefreshTokenNotConsumableException();

                }
            } catch (SQLException e) {
                if (isRevocationConstraintViolation(e)) {
                    throw new IllegalArgumentException("REVOKED_AT_MUST_NOT_BEFORE_CREATED_AT", e);
                }
                throw e;
            }
        });
    }

    @Override
    public Optional<RefreshToken> revokeByTokenHash(String tokenHash, Instant now) {
        if (tokenHash == null) {
            throw InvalidRequestException.nullValue("tokenHash");
        }
        if (tokenHash.isBlank()) {
            throw InvalidRequestException.invalidValue("tokenHash");
        }
        if (now == null) {
            throw InvalidRequestException.nullValue("now");
        }
        return tx.runInTransaction(() -> {
            Connection conn = JdbcTransactionContext.requireCurrent();
            try (var stmt = conn.prepareStatement(SQL_REVOKE_BY_TOKEN_HASH)) {
                stmt.setTimestamp(1, Timestamp.from(now));
                stmt.setString(2, tokenHash);
                try (ResultSet rs = stmt.executeQuery()) {
                    if (rs.next()) {
                        return Optional.of(mapResultSetToRefreshToken(rs));
                    }
                    return Optional.empty();

                }
            } catch (SQLException e) {
                if (isRevocationConstraintViolation(e)) {
                    throw new IllegalArgumentException("REVOKED_AT_MUST_NOT_BEFORE_CREATED_AT", e);
                }
                throw e;
            }
        });
    }

    @Override
    public Optional<RefreshToken> revokeById(UUID tokenId, Instant now) {
        if (tokenId == null) {
            throw InvalidRequestException.nullValue("tokenId");
        }
        if (now == null) {
            throw InvalidRequestException.nullValue("now");
        }
        return tx.runInTransaction(() -> {
            Connection conn = JdbcTransactionContext.requireCurrent();
            try (var stmt = conn.prepareStatement(SQL_REVOKE_BY_ID)) {
                stmt.setTimestamp(1, Timestamp.from(now));
                stmt.setObject(2, tokenId);
                try (ResultSet rs = stmt.executeQuery()) {
                    if (rs.next()) {
                        return Optional.of(mapResultSetToRefreshToken(rs));
                    }
                    return Optional.empty();
                }
            } catch (SQLException e) {
                if (isRevocationConstraintViolation(e)) {
                    throw new IllegalArgumentException("REVOKED_AT_MUST_NOT_BEFORE_CREATED_AT", e);
                }
                throw e;
            }
        });
    }

    @Override
    public int revokeAllByUserId(UUID userId, Instant now) {
        if (userId == null) {
            throw InvalidRequestException.nullValue("userId");
        }
        if (now == null) {
            throw InvalidRequestException.nullValue("now");
        }
        return tx.runInTransaction(() -> {
            Connection conn = JdbcTransactionContext.requireCurrent();
            try (var stmt = conn.prepareStatement(SQL_REVOKE_ALL_BY_USER_ID)) {
                stmt.setTimestamp(1, Timestamp.from(now));
                stmt.setObject(2, userId);
                return stmt.executeUpdate();
            } catch (SQLException e) {
                if (isRevocationConstraintViolation(e)) {
                    throw new IllegalArgumentException("REVOKED_AT_MUST_NOT_BEFORE_CREATED_AT", e);
                }
                throw e;
            }
        });
    }

    // ---------- SQL helpers ----------

    private <T> T withConnection(SqlWork<T> work) {
        Connection current = JdbcTransactionContext.getCurrent();
        if (current != null) {
            try {
                return work.run(current);
            } catch (SQLException e) {
                throw new RuntimeException("Database operation failed", e);
            }
        }

        try (Connection conn = JdbcConnectionFactory.open()) {
            return work.run(conn);
        } catch (SQLException e) {
            throw new RuntimeException("Database operation failed", e);
        }
    }

    @FunctionalInterface
    private interface SqlWork<T> {
        T run(Connection conn) throws SQLException;
    }

    private RefreshToken mapResultSetToRefreshToken(ResultSet rs) throws SQLException {
        UUID id = rs.getObject("id", UUID.class);
        UUID userId = rs.getObject("user_id", UUID.class);
        String tokenHash = rs.getString("token_hash");
        Instant expiresAt = rs.getTimestamp("expires_at").toInstant();
        Timestamp revokedAtTs = rs.getTimestamp("revoked_at");
        Instant revokedAt = revokedAtTs != null ? revokedAtTs.toInstant() : null;
        Instant createdAt = rs.getTimestamp("created_at").toInstant();

        return new RefreshToken(id, userId, tokenHash, expiresAt, revokedAt, createdAt);
    }

    private boolean isRevocationConstraintViolation(SQLException e) {
        return "23514".equals(e.getSQLState()) && e instanceof PSQLException pgException
                && pgException.getServerErrorMessage() != null
                && "chk_refresh_tokens_revocation".equals(pgException.getServerErrorMessage().getConstraint());
    }
}
