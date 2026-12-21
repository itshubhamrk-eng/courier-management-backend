-- Instant Booking (menu code 'quick-booking') moves from Operations to Hub Operations, right
-- after the hub Dashboard and before Consignment Booking. Code, route and ticks are unchanged.

-- 1. Make room after the hub Dashboard.
UPDATE menu_items c
    JOIN menu_items p ON p.id = c.parent_id AND p.code = 'hub-operations'
    JOIN menu_items d ON d.code = 'hub-dashboard'
SET c.display_order = c.display_order + 1
WHERE c.display_order > d.display_order;

-- 2. Move Instant Booking there.
UPDATE menu_items c
    JOIN menu_items p ON p.code = 'hub-operations'
    JOIN menu_items d ON d.code = 'hub-dashboard'
SET c.parent_id = p.id, c.display_order = d.display_order + 1,
    c.updated_at = UTC_TIMESTAMP(6), c.version = c.version + 1
WHERE c.code = 'quick-booking';
