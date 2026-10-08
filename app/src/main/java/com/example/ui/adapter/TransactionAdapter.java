package com.example.ui.adapter;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.RecyclerView;

import com.example.R;
import com.example.data.local.entity.TransactionEntity;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * RecyclerView Adapter for displaying offline transaction tokens with status chips.
 */
public class TransactionAdapter extends RecyclerView.Adapter<TransactionAdapter.TransactionViewHolder> {

    public interface OnTransactionClickListener {
        void onTransactionClick(TransactionEntity entity);
    }

    private final List<TransactionEntity> mList = new ArrayList<>();
    private final SimpleDateFormat mDateFormat = new SimpleDateFormat("MMM dd, hh:mm a", Locale.getDefault());
    private OnTransactionClickListener mListener;

    public void setOnTransactionClickListener(OnTransactionClickListener listener) {
        this.mListener = listener;
    }

    public void setTransactions(List<TransactionEntity> transactions) {
        mList.clear();
        if (transactions != null) {
            mList.addAll(transactions);
        }
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public TransactionViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_transaction, parent, false);
        return new TransactionViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull TransactionViewHolder holder, int position) {
        TransactionEntity entity = mList.get(position);
        Context context = holder.itemView.getContext();

        com.example.security.WalletManager wm = com.example.security.WalletManager.getInstance(context);
        String myMerchantId = wm.getMerchantId();
        String myCustomerId = wm.getCustomerId();

        boolean isPayer = (myCustomerId != null && myCustomerId.equals(entity.getCustomerId()));
        boolean isPayee = (myMerchantId != null && myMerchantId.equals(entity.getMerchantId()));

        if (isPayee && !isPayer) {
            String custName = entity.getCustomerName();
            if (custName == null || custName.trim().isEmpty() || "CallPay User".equalsIgnoreCase(custName)) {
                custName = entity.getCustomerId();
            }
            holder.tvMerchantName.setText("From: " + custName);
        } else {
            String mName = entity.getMerchantName();
            if (mName == null || mName.trim().isEmpty() || "CallPay Store".equalsIgnoreCase(mName) || "Central Cyber Cafe".equalsIgnoreCase(mName)) {
                mName = entity.getMerchantId();
            }
            holder.tvMerchantName.setText("To: " + mName);
        }
        holder.tvTxId.setText(entity.getTransactionId());

        String modeTag = TransactionEntity.MODE_ONLINE.equalsIgnoreCase(entity.getMode()) ? "ONLINE" : "BLUETOOTH";
        holder.tvTimestamp.setText(mDateFormat.format(new Date(entity.getTimestamp())) + " • " + modeTag);
        holder.tvTxAmount.setText(String.format(Locale.US, "₹%.2f", entity.getAmount()));

        String status = entity.getSyncStatus();
        String state = entity.getState();
        if (TransactionEntity.MODE_ONLINE.equalsIgnoreCase(entity.getMode())) {
            if (TransactionEntity.STATE_SETTLED.equals(state) || TransactionEntity.STATUS_SYNC_SUCCESS.equals(status)) {
                holder.chipStatus.setText("SETTLED");
                holder.chipStatus.setBackgroundResource(R.drawable.bg_status_success);
                holder.chipStatus.setTextColor(ContextCompat.getColor(context, R.color.status_success_text));
                holder.ivTxIcon.setImageResource(R.drawable.ic_check_circle);
                holder.ivTxIcon.setBackgroundResource(R.drawable.bg_status_success);
                holder.ivTxIcon.setColorFilter(ContextCompat.getColor(context, R.color.status_success_text));
            } else if (TransactionEntity.STATE_FAILED.equals(state) || TransactionEntity.STATE_REVERSED.equals(state)) {
                holder.chipStatus.setText("REVERSED");
                holder.chipStatus.setBackgroundResource(R.drawable.bg_status_failed);
                holder.chipStatus.setTextColor(ContextCompat.getColor(context, R.color.status_failed_text));
                holder.ivTxIcon.setImageResource(R.drawable.ic_pending);
                holder.ivTxIcon.setBackgroundResource(R.drawable.bg_status_failed);
                holder.ivTxIcon.setColorFilter(ContextCompat.getColor(context, R.color.status_failed_text));
            } else {
                holder.chipStatus.setText("PROCESSING");
                holder.chipStatus.setBackgroundResource(R.drawable.bg_status_pending);
                holder.chipStatus.setTextColor(ContextCompat.getColor(context, R.color.status_pending_text));
                holder.ivTxIcon.setImageResource(R.drawable.ic_sync);
                holder.ivTxIcon.setBackgroundResource(R.drawable.bg_status_pending);
                holder.ivTxIcon.setColorFilter(ContextCompat.getColor(context, R.color.status_pending_text));
            }
        } else {
            // Bluetooth Mode (Section 3.6: Pending / Synced / Failed)
            if (TransactionEntity.STATUS_SYNC_SUCCESS.equals(status) || TransactionEntity.STATE_SETTLED.equals(state)) {
                holder.chipStatus.setText("SYNCED");
                holder.chipStatus.setBackgroundResource(R.drawable.bg_status_success);
                holder.chipStatus.setTextColor(ContextCompat.getColor(context, R.color.status_success_text));
                holder.ivTxIcon.setImageResource(R.drawable.ic_check_circle);
                holder.ivTxIcon.setBackgroundResource(R.drawable.bg_status_success);
                holder.ivTxIcon.setColorFilter(ContextCompat.getColor(context, R.color.status_success_text));
            } else if (TransactionEntity.STATUS_SYNC_FAILED.equals(status) || TransactionEntity.STATE_FAILED.equals(state)) {
                holder.chipStatus.setText("FAILED");
                holder.chipStatus.setBackgroundResource(R.drawable.bg_status_failed);
                holder.chipStatus.setTextColor(ContextCompat.getColor(context, R.color.status_failed_text));
                holder.ivTxIcon.setImageResource(R.drawable.ic_pending);
                holder.ivTxIcon.setBackgroundResource(R.drawable.bg_status_failed);
                holder.ivTxIcon.setColorFilter(ContextCompat.getColor(context, R.color.status_failed_text));
            } else {
                holder.chipStatus.setText("PENDING");
                holder.chipStatus.setBackgroundResource(R.drawable.bg_status_pending);
                holder.chipStatus.setTextColor(ContextCompat.getColor(context, R.color.status_pending_text));
                holder.ivTxIcon.setImageResource(R.drawable.ic_sync);
                holder.ivTxIcon.setBackgroundResource(R.drawable.bg_status_pending);
                holder.ivTxIcon.setColorFilter(ContextCompat.getColor(context, R.color.status_pending_text));
            }
        }

        holder.itemView.setOnClickListener(v -> {
            if (mListener != null) {
                mListener.onTransactionClick(entity);
            }
        });
    }

    @Override
    public int getItemCount() {
        return mList.size();
    }

    static class TransactionViewHolder extends RecyclerView.ViewHolder {
        ImageView ivTxIcon;
        TextView tvMerchantName;
        TextView tvTxId;
        TextView tvTimestamp;
        TextView tvTxAmount;
        TextView chipStatus;

        public TransactionViewHolder(@NonNull View itemView) {
            super(itemView);
            ivTxIcon = itemView.findViewById(R.id.ivTxIcon);
            tvMerchantName = itemView.findViewById(R.id.tvMerchantName);
            tvTxId = itemView.findViewById(R.id.tvTxId);
            tvTimestamp = itemView.findViewById(R.id.tvTimestamp);
            tvTxAmount = itemView.findViewById(R.id.tvTxAmount);
            chipStatus = itemView.findViewById(R.id.chipStatus);
        }
    }
}
