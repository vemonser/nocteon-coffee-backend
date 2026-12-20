package com.nocteon.nocteon_api.audit.enums;

public enum AuditAction {
    // Auth
    USER_REGISTER,
    USER_LOGIN,
    USER_LOGOUT,
    USER_LOGOUT_ALL,
    PASSWORD_CHANGE,
    PASSWORD_RESET_REQUEST,
    PASSWORD_RESET,
    EMAIL_VERIFY,
    EMAIL_VERIFICATION_RESEND,
    OAUTH2_LOGIN,

    // User management
    USER_ROLE_CHANGE,
    USER_STATUS_CHANGE,
    USER_PROFILE_UPDATE,
    USER_AVATAR_UPDATE,
    USER_DELETE,
    USER_RESTORE,
    USER_BLOCKED,
    USER_UNBLOCKED,
    ROLE_CHANGED,
    ROLE_PERMISSIONS_UPDATED,
    ROLE_CREATED,
    ROLE_DELETED,

    // Orders
    ORDER_CREATE,
    ORDER_STATUS_CHANGE,
    ORDER_PAYMENT_RETRY,
    ORDER_PAYMENT_WEBHOOK,
    /** Money was captured on a terminal order: a refund is required (BR-028). */
    ORDER_PAYMENT_LATE_CAPTURE,
    ORDER_CANCEL,
    /** The money went back: a refund the gateway accepted and the store recorded. */
    ORDER_REFUND,
    /** The order confirmation was sent again by hand (support pressed the button). */
    ORDER_CONFIRMATION_RESEND,
    /** A COD courier settlement batch was created. */
    COD_SETTLEMENT_CREATED,
    /** A COD settlement discrepancy was accepted/resolved by finance. */
    COD_SETTLEMENT_RESOLVED,

    // Promo codes
    PROMO_CODE_CREATE,
    PROMO_CODE_UPDATE,
    PROMO_CODE_DELETE,
    PROMO_CODE_REDEEM,
    PROMO_CODE_RESTORE,

    // Soft delete operations
    ENTITY_SOFT_DELETE,
    ENTITY_RESTORE,
    ENTITY_PERMANENT_DELETE,

    // Products
    PRODUCT_CREATE,
    PRODUCT_UPDATE,
    PRODUCT_DELETE,
    // Product tags
    PRODUCT_TAG_CREATE,
    PRODUCT_TAG_UPDATE,
    PRODUCT_TAG_DELETE,
    // Product options
    PRODUCT_OPTION_CREATE,
    PRODUCT_OPTION_UPDATE,
    PRODUCT_OPTION_DELETE,
    PRODUCT_MEDIA_UPLOAD,
    PRODUCT_MEDIA_DELETE,
    PRODUCT_TOGGLE_ACTIVE,
    PRODUCT_TOGGLE_FEATURED,
    /** A variant's stock was changed by hand, with the admin's reason (FE-13). */
    PRODUCT_STOCK_ADJUST,

    // Categories / Lookups
    CATEGORY_CREATE,
    CATEGORY_UPDATE,
    CATEGORY_DELETE,
    CATEGORY_IMAGE_UPLOAD,
    LOOKUP_CREATE,
    LOOKUP_UPDATE,
    LOOKUP_DELETE,
    LOOKUP_IMAGE_UPLOAD,

    // Journal
    JOURNAL_POST_CREATE,
    JOURNAL_POST_UPDATE,
    JOURNAL_POST_DELETE,
    JOURNAL_POST_COVER_UPLOAD,
    JOURNAL_CATEGORY_CREATE,
    JOURNAL_CATEGORY_UPDATE,
    JOURNAL_CATEGORY_DELETE,

    // Contact
    CONTACT_SUBMIT,
    CONTACT_MARK_READ,
    CONTACT_REPLY,
    CONTACT_DELETE,

    // Broadcast
    BROADCAST_CREATE,
    BROADCAST_DELETE,
    /** The broadcast was actually sent to its recipients. */
    BROADCAST_SEND,

    // Newsletter
    NEWSLETTER_SUBSCRIBE,
    NEWSLETTER_UNSUBSCRIBE,

    // Reviews
    REVIEW_CREATE,
    REVIEW_UPDATE,
    REVIEW_APPROVE,
    REVIEW_REJECT,
    REVIEW_FLAG,
    REVIEW_DELETE,

    // Settings
    STORE_SETTINGS_UPDATE,

    // Store policies
    STORE_POLICY_CREATE,
    STORE_POLICY_UPDATE,
    STORE_POLICY_DELETE,

    // Shipping
    SHIPPING_ZONE_CREATE,
    SHIPPING_ZONE_UPDATE,
    SHIPPING_ZONE_DELETE,

    // Address
    ADDRESS_CREATE,
    ADDRESS_UPDATE,
    ADDRESS_DELETE,
    ADDRESS_SET_DEFAULT,

    // Cart / Wishlist
    CART_ADD_ITEM,
    CART_UPDATE_ITEM,
    CART_REMOVE_ITEM,
    CART_CLEAR,
    WISHLIST_ADD,
    WISHLIST_REMOVE
}