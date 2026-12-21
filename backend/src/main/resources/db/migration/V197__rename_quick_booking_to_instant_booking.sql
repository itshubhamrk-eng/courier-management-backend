-- The Quick Booking screen is now called Instant Booking. Only the title the permission
-- screens and sidebar show changes: the menu code ('quick-booking'), its route and every
-- tick already given stay as they are.
UPDATE menu_items SET title = 'Instant Booking' WHERE code = 'quick-booking' AND title = 'Quick Booking';
