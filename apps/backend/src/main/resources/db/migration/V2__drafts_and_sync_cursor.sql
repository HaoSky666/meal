CREATE TABLE recipe_draft (
  tenant_id uuid NOT NULL REFERENCES tenant(id),
  dish_id uuid NOT NULL REFERENCES dish(id) ON DELETE CASCADE,
  steps jsonb NOT NULL,
  updated_by uuid REFERENCES app_user(id),
  updated_at timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY(tenant_id, dish_id)
);
ALTER TABLE outbox_event ADD COLUMN sequence_id bigserial;
CREATE UNIQUE INDEX uk_outbox_sequence ON outbox_event(sequence_id);
