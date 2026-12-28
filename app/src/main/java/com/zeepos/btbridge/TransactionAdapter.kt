package com.zeepos.btbridge

import android.graphics.Color
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.zeepos.btbridge.databinding.ItemTransactionRowBinding
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class TransactionAdapter(
    private val onItemClick: ((LocalTransaction) -> Unit)? = null
) : RecyclerView.Adapter<TransactionAdapter.TxViewHolder>() {

    private var items: List<LocalTransaction> = emptyList()
    private val timeFormat = SimpleDateFormat("dd MMM yyyy, HH:mm", Locale("in", "ID"))

    fun submitList(newItems: List<LocalTransaction>) {
        items = newItems
        notifyDataSetChanged()
    }

    inner class TxViewHolder(
        private val binding: ItemTransactionRowBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(tx: LocalTransaction) {
            binding.tvTxInvoice.text = tx.invoiceNo
            binding.tvTxAmount.text = PosCatalog.formatRupiah(tx.totalAmount)
            binding.tvTxItemsPreview.text = buildItemsPreview(tx.payloadJson)

            val dateText = timeFormat.format(Date(tx.createdAt))
            val shortRef = tx.clientTxId.take(8).uppercase(Locale.getDefault())
            binding.tvTxMeta.text = "${tx.cashier} • $dateText • Ref #$shortRef"

            when (tx.syncStatus) {
                TransactionStore.STATUS_SYNCED -> {
                    binding.tvTxStatusBadge.text = "Terkirim ke Server"
                    binding.tvTxStatusBadge.setTextColor(Color.parseColor("#38BDF8"))
                    binding.tvTxStatusBadge.setBackgroundColor(Color.parseColor("#13303E"))
                }
                TransactionStore.STATUS_FAILED -> {
                    binding.tvTxStatusBadge.text = "Perlu Kirim Ulang"
                    binding.tvTxStatusBadge.setTextColor(Color.parseColor("#F87171"))
                    binding.tvTxStatusBadge.setBackgroundColor(Color.parseColor("#311A22"))
                }
                else -> {
                    binding.tvTxStatusBadge.text = "Menunggu Kirim"
                    binding.tvTxStatusBadge.setTextColor(Color.parseColor("#FBBF24"))
                    binding.tvTxStatusBadge.setBackgroundColor(Color.parseColor("#2D2618"))
                }
            }

            binding.root.setOnClickListener {
                onItemClick?.invoke(tx)
            }
        }

        private fun buildItemsPreview(payloadJson: String): String {
            return try {
                val obj = JSONObject(payloadJson)
                val arr = obj.optJSONArray("items") ?: return "Transaksi penjualan"
                if (arr.length() == 0) return "Transaksi penjualan"
                val parts = mutableListOf<String>()
                for (i in 0 until arr.length().coerceAtMost(3)) {
                    val item = arr.optJSONObject(i) ?: continue
                    val name = item.optString("name", "Item")
                    val qty = item.optInt("qty", 1)
                    parts.add("$name (${qty}x)")
                }
                val suffix = if (arr.length() > 3) ", +${arr.length() - 3} lainnya" else ""
                parts.joinToString(", ") + suffix
            } catch (_: Exception) {
                "Transaksi penjualan"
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
