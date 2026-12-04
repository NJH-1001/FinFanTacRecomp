/* Presentation-only CRT filter. No guest memory or code changes.
 *
 * The two looks are the Weltall project's CRT presets ("Monitor" and "TV"),
 * expressed in the units of the framework's CRT pass: scanlines and mask
 * strength as shares, mask triads per picture height, blur in native pixels
 * along a line, glow radius in lines, corners in picture heights. */
#include "mod_plugins.h"
#include <stdlib.h>
#include <string.h>

#define FFT_CRT_PACKAGE "fft.presentation.crt"

/* A studio monitor fed RGB: sharp, a fine aperture grille, a flat face. */
static const PSXModCrtLook k_monitor = {
    .scanlines = 0.9f,
    .mask_kind = 1,
    .mask_triads = 480.0f,
    .mask_strength = 0.4f,
    .luma_blur = 0.03f,
    .chroma_blur = 0.03f,
    .glow_amount = 0.01f,
    .glow_radius = 1.0f,
};

/* A television fed S-Video: softer colour, a slot mask, curved glass. */
static const PSXModCrtLook k_tv = {
    .scanlines = 0.7f,
    .mask_kind = 2,
    .mask_triads = 360.0f,
    .mask_strength = 0.4f,
    .luma_blur = 0.171f,
    .chroma_blur = 0.471f,
    .glow_amount = 0.03f,
    .glow_radius = 1.5f,
    .curve_x = 0.03f,
    .curve_y = 0.045f,
    .corner_radius = 0.04f,
    .vignette = 0.2f,
};

static void fft_crt_activate(void) {
    char look[16] = "";
    /* Untouched or unreadable, the option means its default: Monitor. */
    (void)psx_mod_option_value(FFT_CRT_PACKAGE, "crt", "look", look, sizeof look);
    if (!psx_mod_set_crt_look(strcmp(look, "tv") == 0 ? &k_tv : &k_monitor))
        abort();
}

PSX_MOD_CONSTRUCTOR(fft_register_crt) {
    if (!psx_mod_register_activation_plugin("fft.crt", fft_crt_activate))
        abort();
}
