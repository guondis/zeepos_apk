package com.zeepos.btbridge

import android.graphics.Color
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.zeepos.btbridge.databinding.ItemTransactionRowBinding
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class TransactionAdapter(
    private val onItemClick: ((LocalTransaction) -> Unit)? = null
) : RecyclerView.Adapter<TransactionAdapter.TxViewHolder>() {

    private var items: List<LocalTransaction> = emptyList()
    private val timeFormat = SimpleDateFormat("dd/MM/yyyy HH:mm:ss", Locale.getDefault())

    fun submitList(newItems: List<LocalTransaction>) {
        items = newItems
        notifyDataSetChanged()
    }

    inner class TxViewHolder(
        private val binding: ItemTransactionRowBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(tx: LocalTransaction) {
            binding.tvTxInvoice.text = tx.invoiceNo
            binding.tvTxClientId.text = "client_tx_id: ${tx.clientTxId}"
            val dateText = timeFormat.format(Date(tx.createdAt))
            binding.tvTxMeta.text = "${tx.cashier} • $dateText"
            binding.tvTxAmount.text = PosCatalog.formatRupiah(tx.totalAmount)

            when (tx.syncStatus) {
                TransactionStore.STATUS_SYNCED -> {
                    binding.tvTxStatusBadge.text = "SYNCED"
                    binding.tvTxStatusBadge.setTextColor(Color.parseColor("#0F766E"))
                    binding.tvTxStatusBadge.setBackgroundColor(Color.parseColor("#CCFBF1"))
                }
                TransactionStore.STATUS_FAILED -> {
                    binding.tvTxStatusBadge.text =
                        if (tx.retryCount > 0) "FAILED • retry ${tx.retryCount}x"
                        else "FAILED • Offline / Menunggu Sync"
                    binding.tvTxStatusBadge.setTextColor(Color.parseColor("#B91C1C"))
                    binding.tvTxStatusBadge.setBackgroundColor(Color.parseColor("#FEE2E2"))
                }
                else -> {
                    binding.tvTxStatusBadge.text = "PENDING • Offline / Menunggu Sync"
                    binding.tvTxStatusBadge.setTextColor(Color.parseColor("#92400E"))
                    binding.tvTxStatusBadge.setBackgroundColor(Color.parseColor("#FEF3C7"))
                }
            }

            binding.root.setOnClickListener {
                onItemClick?.invoke(tx)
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
