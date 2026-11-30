package com.numberone.numberone.core.config

/**
 * Compile-time feature switches. Flip a value here and rebuild.
 */
object FeatureFlags {
    /**
     * Promo codes are hidden until the server applies discounts at purchase time.
     * Today validate_promo_code only previews a discount; purchases still charge the full price,
     * so showing the preview would mislead customers.
     */
    const val PROMO_CODES = false
}
