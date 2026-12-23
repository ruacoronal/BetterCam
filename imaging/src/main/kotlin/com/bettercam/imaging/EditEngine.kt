package com.bettercam.imaging

/** Runs a whole [EditRecipe]. The editor preview, the saved file and the camera all go through here. */
object EditEngine {
    /**
     * Never modifies [src].
     * @param look resolved from [EditRecipe.lookId]; [cube] is its table if it was imported.
     * @param mask subject mask in [src] coordinates, needed for portrait blur.
     */
    fun render(src: Raster, recipe: EditRecipe, look: Look? = null, cube: Lut3D? = null, mask: Plane? = null): Raster {
        var image = src
        if (recipe.portrait != null && mask != null) image = PortraitBlur.apply(image, mask, recipe.portrait)
        image = GeometryOps.apply(image, recipe.geometry)
        val detail = if (look == null) recipe.detail else recipe.detail + look.detail.scaled(recipe.lookIntensity)
        image = Detail.denoise(image, detail.noise)
        if (image === src) image = src.copy()
        LocalTone.apply(image, detail)
        val lut = bakeColor(recipe.color, look, recipe.lookIntensity, cube)
        if (lut !== Lut3D.IDENTITY) lut.apply(image)
        image = Detail.sharpen(image, detail.sharpness, minOf(image.width, image.height) / 2200f)
        Finish.apply(image, detail)
        return InstantFrame.apply(image, recipe.frame)
    }
}
