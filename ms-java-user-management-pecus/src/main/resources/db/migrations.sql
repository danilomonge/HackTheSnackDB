-- Changes to the tables of schema.sql, applied on every start before Hibernate checks the schema.
-- Every statement can run again without effect.

-- A private product, with its recipe, is only shown to the account that created it.
ALTER TABLE product ADD COLUMN IF NOT EXISTS dn_private boolean NOT NULL DEFAULT false;

-- Public names are unique. Private ones only within their account, so that they neither
-- block a name for others nor reveal that it exists.
CREATE UNIQUE INDEX IF NOT EXISTS ux_product_name_public  ON product (dx_name) WHERE dn_activo AND NOT dn_private;
CREATE UNIQUE INDEX IF NOT EXISTS ux_product_name_private ON product (dn_usuario_creador, dx_name) WHERE dn_activo AND dn_private;
DROP INDEX IF EXISTS ux_product_name_active;

CREATE INDEX IF NOT EXISTS ix_recipe_substance ON recipe (fk_substance_id);
