package com.liverec.desktop.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import com.liverec.desktop.ui.theme.LiveRecDesktopTheme
import org.junit.Test
import javax.swing.SwingUtilities

@OptIn(ExperimentalComposeUiApi::class)
class ScrollbarLayoutTest {
    @Test fun `unmeasured empty scroll states render without NaN`() {
        for (height in listOf(1, 20, 200)) {
            SwingUtilities.invokeAndWait {
                val scene = ImageComposeScene(200, height, Density(1f)) {
                    LiveRecDesktopTheme {
                        Row(Modifier.fillMaxSize()) {
                            AppVerticalScrollbar(rememberScrollState(), Modifier.fillMaxHeight())
                            AppVerticalScrollbar(rememberLazyListState(), Modifier.fillMaxHeight())
                            AppVerticalScrollbar(rememberLazyGridState(), Modifier.fillMaxHeight())
                        }
                    }
                }
                try { repeat(3) { scene.render(System.nanoTime()).close() } }
                finally { scene.close() }
            }
        }
    }
}
