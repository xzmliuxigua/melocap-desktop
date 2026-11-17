package com.liverec.desktop.ui.components

import org.junit.Assert.*
import org.junit.Test
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.awt.image.BufferedImage
import javax.imageio.ImageIO

class ThumbnailCacheTest {
    @get:Rule val temp = TemporaryFolder()
    @Test fun `repeated thumbnail requests reuse decode and replaced files invalidate it`() {
        val file = temp.newFile("cover.png")
        ImageIO.write(BufferedImage(8,8,BufferedImage.TYPE_INT_RGB),"png",file)
        val first = ThumbnailCache.load(file)!!
        assertSame(first, ThumbnailCache.load(file))
        ImageIO.write(BufferedImage(16,9,BufferedImage.TYPE_INT_RGB),"png",file)
        val replaced = ThumbnailCache.load(file)!!
        assertNotSame(first, replaced)
        assertEquals(16,replaced.width)
        assertEquals(9,replaced.height)
        file.delete()
        assertNull(ThumbnailCache.load(file))
    }
    @Test fun `invalid images do not enter the decoded cache`() {
        val file=temp.newFile("broken.png")
        file.writeText("not an image")
        assertNull(ThumbnailCache.load(file))
        ImageIO.write(BufferedImage(4,4,BufferedImage.TYPE_INT_RGB),"png",file)
        assertNotNull(ThumbnailCache.load(file))
    }
}
