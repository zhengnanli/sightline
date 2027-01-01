package sightline

import sightline.camera.Brand
import sightline.canon.Canon
import sightline.nikon.Nikon
import sightline.sony.Sony

/** The only place where the app names the brands. LocationService on Android also needs the Bluetooth of Nikon. */
val brands: List<Brand> = listOf(Nikon, Canon, Sony)
val makers = brands.map { it.maker }

/** The collection of the app has recipes of this kind. */
val recipeFiles = brands.firstNotNullOf { it.recipes }
val recipeMaker = brands.first { it.recipes != null }.name
