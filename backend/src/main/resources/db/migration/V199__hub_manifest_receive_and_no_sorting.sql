-- Hub Operations: "In Scan" is now "Manifest Receive", and Sorting is gone (not used).
UPDATE menu_items SET title = 'Manifest Receive' WHERE code = 'hub-in-scan' AND title = 'In Scan';
UPDATE menu_items SET is_active = FALSE WHERE code = 'hub-sorting';
