package com.zeepos.btbridge

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.zeepos.btbridge.databinding.ItemPosProductBinding

class PosProductAdapter(
    private val products: List<PosProduct>,
    private val getQty: (String) -> Int,
    private val onAdd: (PosProduct) -> Unit,
    private val onDecrement: (PosProduct) -> Unit
) : RecyclerView.Adapter<PosProductAdapter.ProductViewHolder>() {

    inner class ProductViewHolder(
        private val binding: ItemPosProductBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(product: PosProduct) {
            val qty = getQty(product.id)
            binding.tvCategory.text = product.category
            binding.tvProductName.text = product.name
            binding.tvProductPrice.text = PosCatalog.formatRupiah(product.price)

            if (qty > 0) {
                binding.tvQtyBadge.visibility = View.VISIBLE
                binding.tvQtyBadge.text = "${qty}x"
                binding.qtyControls.visibility = View.VISIBLE
                binding.tvCardQty.text = qty.toString()
            } else {
                binding.tvQtyBadge.visibility = View.GONE
                binding.qtyControls.visibility = View.GONE
            }

            binding.root.setOnClickListener { onAdd(product) }
            binding.btnCardPlus.setOnClickListener { onAdd(product) }
            binding.btnCardMinus.setOnClickListener { onDecrement(product) }
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ProductViewHolder {
        val binding = ItemPosProductBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return ProductViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ProductViewHolder, position: Int) {
        holder.bind(products[position])
    }

    override fun getItemCount(): Int = products.size
}
