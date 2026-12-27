package com.zeepos.btbridge

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.zeepos.btbridge.databinding.ItemCartRowBinding

class CartItemAdapter(
    private val onAdd: (PosProduct) -> Unit,
    private val onDecrement: (PosProduct) -> Unit
) : RecyclerView.Adapter<CartItemAdapter.CartViewHolder>() {

    private var items: List<CartItem> = emptyList()

    fun submitList(newItems: List<CartItem>) {
        items = newItems
        notifyDataSetChanged()
    }

    inner class CartViewHolder(
        private val binding: ItemCartRowBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: CartItem) {
            binding.tvCartItemName.text = item.product.name
            binding.tvCartItemMeta.text =
                "${item.qty} x ${PosCatalog.formatRupiah(item.product.price)}"
            binding.tvCartItemSubtotal.text = PosCatalog.formatRupiah(item.subtotal)
            binding.tvCartRowQty.text = item.qty.toString()

            binding.btnCartPlus.setOnClickListener { onAdd(item.product) }
            binding.btnCartMinus.setOnClickListener { onDecrement(item.product) }
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): CartViewHolder {
        val binding = ItemCartRowBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return CartViewHolder(binding)
    }

    override fun onBindViewHolder(holder: CartViewHolder, position: Int) {
        holder.bind(items[position])
    }

    override fun getItemCount(): Int = items.size
}
