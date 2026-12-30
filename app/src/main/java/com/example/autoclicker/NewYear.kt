package com.example.autoclicker

import android.app.Activity
import android.graphics.BitmapFactory
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout

// Новогодние украшения. Чтобы убрать их, достаточно удалить картинки ny_*.png
// из res/drawable: без картинок этот код ничего не показывает.
object NewYear {

    private fun image(a: Activity, name: String): ImageView? {
        val id = a.resources.getIdentifier(name, "drawable", a.packageName)
        if (id == 0) return null
        val opts = BitmapFactory.Options()
        opts.inScaled = false
        val bmp = BitmapFactory.decodeResource(a.resources, id, opts) ?: return null
        val v = ImageView(a)
        v.setImageBitmap(bmp)
        v.adjustViewBounds = true
        return v
    }

    private fun dp(a: Activity, v: Int): Int = (v * a.resources.displayMetrics.density).toInt()

    private fun garland(a: Activity, root: LinearLayout, name: String) {
        val v = image(a, name) ?: return
        val lp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        )
        // растягиваем гирлянду до краёв экрана
        lp.setMargins(-root.paddingLeft, 0, -root.paddingRight, 0)
        root.clipToPadding = false
        root.setPadding(root.paddingLeft, dp(a, 32), root.paddingRight, root.paddingBottom)
        root.addView(v, 0, lp)
    }

    fun main(a: Activity, root: LinearLayout, header: LinearLayout) {
        garland(a, root, "ny_top")
        image(a, "ny_hat")?.let {
            val lp = LinearLayout.LayoutParams(dp(a, 34), dp(a, 34))
            lp.marginEnd = dp(a, 6)
            header.addView(it, 0, lp)
        }
        image(a, "ny_bottom")?.let {
            val lp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            )
            lp.topMargin = dp(a, 20)
            root.addView(it, lp)
        }
    }

    fun settings(a: Activity, root: LinearLayout) {
        garland(a, root, "ny_gold")
    }
}
