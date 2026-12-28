package com.zeepos.btbridge

import android.graphics.Color
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.zeepos.btbridge.databinding.ItemTransactionRowBinding
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class TransactionAdapter : RecyclerView.Adapter<TransactionAdapter.TxViewHolder>() {

    private var items: List<LocalTransaction> = emptyList()
    private val timeFormat = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault())

    fun submitList(newItems: List<LocalTransaction>) {
        items = newItems
        notifyDataSetChanged()
    }

    inner class TxViewHolder(
        private val binding: ItemTransactionRowBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(tx: LocalTransaction) {
            binding.tvTxInvoice.text = tx.invoiceNo
            val shortId = tx.clientTxId.take(8)
            val dateText = timeFormat.format(Date(tx.createdAt))
            binding.tvTxMeta.text = "${tx.cashier} • $dateText • #$shortId"
            binding.tvTxAmount.text = PosCatalog.formatRupiah(tx.totalAmount)

            when (tx.syncStatus) {
                TransactionStore.STATUS_SYNCED -> {
                    binding.tvTxStatusBadge.text = "Synced"
                    binding.tvTxStatusBadge.setTextColor(Color.parseColor("#0F766E"))
                    binding.tvTxStatusBadge.setBackgroundColor(Color.parseColor("#CCFBF1"))
                }
                TransactionStore.STATUS_FAILED -> {
                    binding.tvTxStatusBadge.text =
                        if (tx.retryCount > 0) "Offline / Menunggu Sync (${tx.retryCount}x)"
                        else "Offline / Menunggu Sync"
                    binding.tvTxStatusBadge.setTextColor(Color.parseColor("#92400E"))
                    binding.tvTxStatusBadge.setBackgroundColor(Color.parseColor("#FEF3C7"))
                }
                else -> {
                    binding.tvTxStatusBadge.text = "Offline / Menunggu Sync"
                    binding.tvTxStatusBadge.setTextColor(Color.parseColor("#92400E"))
                    binding.tvTxStatusBadge.setBackgroundColor(Color.parseColor("#FEF3C7"))
                }
            }
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): TxViewHolder {
        val binding = ItemTransactionRowBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return TxViewHolder(binding)
    }

    override fun onBindViewHolder(holder: TxViewHolder, position: Int) {
        holder.bind(items[position])
    }

    override fun getItemCount(): Int = items.size
}
