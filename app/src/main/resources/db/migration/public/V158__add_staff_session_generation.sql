-- Existing sessions keep their null generation until the employee is reactivated.
-- A nullable column with no default avoids rewriting the staff table.
ALTER TABLE staff ADD COLUMN IF NOT EXISTS session_generation UUID;
