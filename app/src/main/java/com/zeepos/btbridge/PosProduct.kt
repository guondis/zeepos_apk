package com.zeepos.btbridge

import java.text.NumberFormat
import java.util.Locale

data class PosProduct(
    val id: String,
    val name: String,
    val price: Int,
    val category: String
)

data class CartItem(
    val product: PosProduct,
    var qty: Int
) {
    val subtotal: Int
        get() = product.price * qty
}

object PosCatalog {
    val products: List<PosProduct> = listOf(
        PosProduct("nasgor", "Nasi Goreng Spesial", 25000, "Makanan"),
        PosProduct("mieayam", "Mie Ayam Bakso", 20000, "Makanan"),
        PosProduct("geprek", "Ayam Geprek Sambal Matah", 24000, "Makanan"),
        PosProduct("rotibakar", "Roti Bakar Coklat Keju", 18000, "Snack"),
        PosProduct("kopisusu", "Es Kopi Susu Gula Aren", 16000, "Minuman"),
        PosProduct("esteh", "Es Teh Manis", 6000, "Minuman")
    )

    private val rupiahFormat: NumberFormat by lazy {
        NumberFormat.getInstance(Locale("in", "ID"))
    }

    fun formatRupiah(amount: Int): String {
        return "Rp ${rupiahFormat.format(amount)}"
    }
}
