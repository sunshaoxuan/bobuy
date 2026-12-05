-- Add the independently editable purchase/execution date without breaking rolling
-- deployments. The insert trigger is the database creation default: an old binary
-- that omits the new column gets that row's delivery date. Updates intentionally do
-- not synchronize the two dates.
ALTER TABLE bb_trip ADD COLUMN IF NOT EXISTS execution_date date;
UPDATE bb_trip SET execution_date = delivery_date WHERE execution_date IS NULL;

CREATE OR REPLACE FUNCTION bb_trip_default_execution_date() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
  IF NEW.execution_date IS NULL THEN
    NEW.execution_date := NEW.delivery_date;
  END IF;
  RETURN NEW;
END;
$$;

CREATE OR REPLACE TRIGGER bb_trip_default_execution_date_on_insert
BEFORE INSERT ON bb_trip
FOR EACH ROW EXECUTE FUNCTION bb_trip_default_execution_date();

ALTER TABLE bb_trip ALTER COLUMN execution_date SET NOT NULL;
