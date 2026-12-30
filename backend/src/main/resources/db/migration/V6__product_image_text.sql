ALTER TABLE products
    ALTER COLUMN image_url TYPE TEXT;

ALTER TABLE barcode_lookup_cache
    ALTER COLUMN image_url TYPE TEXT;
