package br.org.vnaacessivel.ui

import android.content.Context
import android.util.AttributeSet
import android.widget.LinearLayout
import br.org.vnaacessivel.R

/**
 * Coluna de conteúdo com largura máxima. Em celulares ocupa a largura
 * disponível; em tablets fica centralizada, com margens maiores.
 */
class ContentLinearLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : LinearLayout(context, attrs, defStyleAttr) {

    private val maxContentWidth = resources.getDimensionPixelSize(R.dimen.content_max_width)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val mode = MeasureSpec.getMode(widthMeasureSpec)
        val size = MeasureSpec.getSize(widthMeasureSpec)
        val adjusted = if (maxContentWidth > 0 && mode != MeasureSpec.UNSPECIFIED && size > maxContentWidth) {
            MeasureSpec.makeMeasureSpec(maxContentWidth, MeasureSpec.EXACTLY)
        } else {
            widthMeasureSpec
        }
        super.onMeasure(adjusted, heightMeasureSpec)
    }
}
