package com.example.autoclicker

import android.app.Activity
import android.graphics.BitmapFactory
import android.graphics.Rect
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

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

    // колпак надет на последнюю букву названия
    private fun hat(a: Activity, header: LinearLayout) {
        val hat = image(a, "ny_hat") ?: return
        val title = header.getChildAt(0) as? TextView ?: return
        val pic = hat.drawable
        val w = dp(a, 32)
        val h = w * pic.intrinsicHeight / pic.intrinsicWidth
        val top = dp(a, 12)

        val paint = title.paint
        val last = title.text.toString().takeLast(1)
        val bounds = Rect()
        paint.getTextBounds(last, 0, last.length, bounds)
        // точка на верхушке последней буквы, куда садится край колпака
        val x = paint.measureText(title.text.toString()) - paint.measureText(last) / 2
        val y = top - paint.fontMetrics.top + bounds.top + dp(a, 1)

        val box = FrameLayout(a)
        val oldParams = title.layoutParams
        header.removeView(title)
        val titleLp = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        )
        titleLp.topMargin = top
        box.addView(title, titleLp)
        val hatLp = FrameLayout.LayoutParams(w, h)
        hatLp.leftMargin = (x - w * 0.38f).toInt()
        hatLp.topMargin = maxOf(0, (y - h * 0.66f).toInt())
        box.addView(hat, hatLp)
        header.addView(box, 0, oldParams)
    }

    fun main(a: Activity, root: LinearLayout, header: LinearLayout) {
        garland(a, root, "ny_top")
        hat(a, header)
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
