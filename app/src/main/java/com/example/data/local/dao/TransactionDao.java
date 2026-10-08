package com.example.data.local.dao;

import androidx.annotation.NonNull;
import androidx.lifecycle.LiveData;
import androidx.room.Dao;
import androidx.room.Insert;
import androidx.room.OnConflictStrategy;
import androidx.room.Query;
import androidx.room.Update;

import com.example.data.local.entity.TransactionEntity;

import java.util.List;

/**
 * Data Access Object for local offline transaction operations.
 * Provides atomic persistence with conflict resolution for deferred settlements.
 */
@Dao
public interface TransactionDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    void insert(TransactionEntity transaction);

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    void insertAll(List<TransactionEntity> transactions);

    @Update
    void update(TransactionEntity transaction);

    @Query("SELECT * FROM transactions ORDER BY timestamp DESC")
    @NonNull
    LiveData<List<TransactionEntity>> getAllTransactionsLive();

    @Query("SELECT * FROM transactions ORDER BY timestamp DESC")
    @NonNull
    List<TransactionEntity> getAllTransactionsSync();

    @Query("SELECT * FROM transactions WHERE sync_status = :status ORDER BY timestamp ASC")
    @NonNull
    List<TransactionEntity> getTransactionsByStatus(String status);

    @Query("SELECT * FROM transactions WHERE sync_status = :status ORDER BY timestamp ASC")
    @NonNull
    LiveData<List<TransactionEntity>> getTransactionsByStatusLive(String status);

    @Query("SELECT * FROM transactions WHERE transaction_id = :txId LIMIT 1")
    TransactionEntity getTransactionById(String txId);

    @Query("UPDATE transactions SET sync_status = :status, synced_at = :syncedAt WHERE transaction_id = :txId")
    int updateSyncStatus(String txId, String status, Long syncedAt);

    @Query("UPDATE transactions SET retry_count = retry_count + 1 WHERE transaction_id = :txId")
    void incrementRetryCount(String txId);

    @Query("SELECT COUNT(*) FROM transactions WHERE sync_status = 'SYNC_PENDING'")
    LiveData<Integer> getPendingCountLive();

    @Query("SELECT COUNT(*) FROM transactions WHERE sync_status = 'SYNC_PENDING'")
    int getPendingCountSync();

    @Query("SELECT SUM(amount) FROM transactions WHERE sync_status = 'SYNC_SUCCESS'")
    Double getTotalSettledAmount();

    @Query("SELECT SUM(amount) FROM transactions WHERE sync_status = 'SYNC_PENDING'")
    Double getTotalPendingAmount();

    @Query("DELETE FROM transactions")
    void deleteAll();
}
