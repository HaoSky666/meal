ALTER TABLE recipe_version ADD COLUMN description text NOT NULL DEFAULT '';
ALTER TABLE recipe_version ADD COLUMN ingredients jsonb NOT NULL DEFAULT '[]'::jsonb;
ALTER TABLE recipe_draft ADD COLUMN description text NOT NULL DEFAULT '';
ALTER TABLE recipe_draft ADD COLUMN ingredients jsonb NOT NULL DEFAULT '[]'::jsonb;
