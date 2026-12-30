-- Reference SQLite schema. Enable foreign keys on every connection.
PRAGMA foreign_keys = ON;
BEGIN;

CREATE TABLE profile (
    id TEXT NOT NULL PRIMARY KEY,
    singleton INTEGER NOT NULL UNIQUE DEFAULT 1 CHECK (singleton = 1),
    zone_id TEXT NOT NULL,
    age_years INTEGER CHECK (age_years > 0),
    theme TEXT NOT NULL DEFAULT 'system' CHECK (theme IN ('system','light','dark')),
    height_cm TEXT,
    sex TEXT CHECK (sex IN ('M','F')),
    activity INTEGER CHECK (activity BETWEEN 0 AND 3),
    last_export_ms INTEGER
);

CREATE TABLE measurement_type (
    id TEXT NOT NULL PRIMARY KEY,
    code TEXT UNIQUE CHECK (code IN ('weight','waist','hips','chest','body_fat')),
    name TEXT NOT NULL CHECK (length(trim(name)) > 0),
    unit TEXT NOT NULL CHECK (length(trim(unit)) > 0),
    archived INTEGER NOT NULL DEFAULT 0 CHECK (archived IN (0,1)),
    CHECK (code IS NULL OR
           (code = 'weight' AND unit = 'kg') OR
           (code IN ('waist','hips','chest') AND unit = 'cm') OR
           (code = 'body_fat' AND unit = 'percent'))
);

CREATE TABLE measurement (
    id TEXT NOT NULL PRIMARY KEY,
    type_id TEXT NOT NULL REFERENCES measurement_type(id),
    local_day TEXT NOT NULL,
    reading TEXT NOT NULL CHECK (reading GLOB '*[0-9]*' AND
        reading NOT GLOB '*[^0-9.]*' AND reading NOT GLOB '*.*.*'),
    UNIQUE (type_id, local_day)
);
CREATE INDEX measurement_day ON measurement(local_day);

CREATE TABLE goal (
    id TEXT NOT NULL PRIMARY KEY,
    effective_day TEXT NOT NULL UNIQUE,
    kcal INTEGER CHECK (kcal > 0),
    source TEXT NOT NULL CHECK (source IN ('manual','maintenance','off')),
    CHECK ((source = 'off') = (kcal IS NULL))
);

CREATE TABLE product (
    id TEXT NOT NULL PRIMARY KEY,
    current_version_id TEXT NOT NULL,
    archived INTEGER NOT NULL DEFAULT 0 CHECK (archived IN (0,1)),
    FOREIGN KEY (id, current_version_id) REFERENCES product_version(product_id, id)
        DEFERRABLE INITIALLY DEFERRED
);

CREATE TABLE product_version (
    id TEXT NOT NULL PRIMARY KEY,
    product_id TEXT NOT NULL REFERENCES product(id),
    version_no INTEGER NOT NULL CHECK (version_no > 0),
    created_ms INTEGER NOT NULL,
    name TEXT NOT NULL CHECK (length(trim(name)) > 0),
    basis TEXT NOT NULL CHECK (basis IN ('100g','100ml','serving')),
    serving_g TEXT,
    serving_ml TEXT,
    -- Mass of one piece, or total net mass of a counted group.
    piece_mass_g TEXT,
    piece_count INTEGER,
    piece_estimated INTEGER NOT NULL DEFAULT 0 CHECK (piece_estimated IN (0,1)),
    kcal TEXT NOT NULL,
    protein_g TEXT,
    fat_g TEXT,
    carbs_g TEXT,
    CHECK (piece_mass_g IS NULL OR
           (piece_mass_g GLOB '*[1-9]*' AND piece_mass_g NOT GLOB '*[^0-9.]*'
            AND piece_mass_g NOT GLOB '*.*.*')),
    CHECK (piece_count IS NULL OR
           (typeof(piece_count) = 'integer' AND piece_count > 0
            AND piece_mass_g IS NOT NULL AND piece_estimated = 1)),
    CHECK (piece_estimated = 0 OR piece_mass_g IS NOT NULL),
    CHECK (piece_mass_g IS NULL OR basis = '100g' OR
           (serving_g IS NOT NULL AND (basis = 'serving' OR serving_ml IS NOT NULL))),
    UNIQUE (product_id, version_no),
    UNIQUE (product_id, id)
);

CREATE TABLE recipe (
    id TEXT NOT NULL PRIMARY KEY,
    name TEXT NOT NULL CHECK (length(trim(name)) > 0),
    current_version_id TEXT NOT NULL,
    archived INTEGER NOT NULL DEFAULT 0 CHECK (archived IN (0,1)),
    FOREIGN KEY (id, current_version_id) REFERENCES recipe_version(recipe_id, id)
        DEFERRABLE INITIALLY DEFERRED
);

CREATE TABLE recipe_version (
    id TEXT NOT NULL PRIMARY KEY,
    recipe_id TEXT NOT NULL REFERENCES recipe(id),
    version_no INTEGER NOT NULL CHECK (version_no > 0),
    created_ms INTEGER NOT NULL,
    label TEXT,
    yield_g TEXT,
    servings TEXT,
    CHECK (yield_g IS NOT NULL OR servings IS NOT NULL),
    UNIQUE (recipe_id, version_no),
    UNIQUE (recipe_id, id)
);

CREATE TABLE ingredient (
    id TEXT NOT NULL PRIMARY KEY,
    recipe_version_id TEXT NOT NULL REFERENCES recipe_version(id),
    position INTEGER NOT NULL CHECK (position >= 0),
    product_version_id TEXT NOT NULL REFERENCES product_version(id),
    amount TEXT NOT NULL,
    unit TEXT NOT NULL CHECK (unit IN ('g','ml','serving','piece')),
    UNIQUE (recipe_version_id, position)
);
CREATE INDEX ingredient_product ON ingredient(product_version_id);

-- One immutable portion, shared by diary rows, templates and undo history.
CREATE TABLE portion (
    id TEXT NOT NULL PRIMARY KEY,
    name TEXT NOT NULL CHECK (length(trim(name)) > 0),
    product_version_id TEXT REFERENCES product_version(id),
    recipe_version_id TEXT REFERENCES recipe_version(id),
    amount TEXT,
    unit TEXT CHECK (unit IN ('g','ml','serving','piece')),
    estimated_kcal TEXT,
    CHECK ((amount IS NULL) = (unit IS NULL)),
    CHECK (
        (product_version_id IS NULL AND recipe_version_id IS NULL)
        OR (amount IS NOT NULL AND estimated_kcal IS NULL AND
            ((product_version_id IS NULL) <> (recipe_version_id IS NULL)))
    ),
    CHECK (recipe_version_id IS NULL OR unit <> 'ml'),
    CHECK (unit <> 'piece' OR product_version_id IS NOT NULL)
);
CREATE INDEX portion_product ON portion(product_version_id);
CREATE INDEX portion_recipe ON portion(recipe_version_id);

CREATE TABLE meal_template (
    id TEXT NOT NULL PRIMARY KEY,
    name TEXT NOT NULL CHECK (length(trim(name)) > 0)
);
CREATE TABLE template_line (
    id TEXT NOT NULL PRIMARY KEY,
    template_id TEXT NOT NULL REFERENCES meal_template(id) ON DELETE CASCADE,
    meal TEXT NOT NULL CHECK (meal IN ('breakfast','lunch','dinner','snack')),
    position INTEGER NOT NULL CHECK (position >= 0),
    portion_id TEXT NOT NULL REFERENCES portion(id),
    UNIQUE (template_id, meal, position)
);
CREATE INDEX template_portion ON template_line(portion_id);

CREATE TABLE diary_entry (
    id TEXT NOT NULL PRIMARY KEY,
    local_day TEXT NOT NULL,
    meal TEXT NOT NULL CHECK (meal IN ('breakfast','lunch','dinner','snack')),
    portion_id TEXT NOT NULL REFERENCES portion(id),
    recorded_ms INTEGER NOT NULL
);
CREATE INDEX diary_day ON diary_entry(local_day, meal, recorded_ms, id);
CREATE INDEX diary_portion ON diary_entry(portion_id, recorded_ms);
CREATE INDEX diary_recent ON diary_entry(recorded_ms DESC, id);

CREATE TABLE diary_operation (
    id TEXT NOT NULL PRIMARY KEY,
    kind TEXT NOT NULL CHECK (kind IN ('append','replace','delete')),
    created_ms INTEGER NOT NULL,
    undone_ms INTEGER
);
CREATE TABLE operation_line (
    operation_id TEXT NOT NULL REFERENCES diary_operation(id),
    phase TEXT NOT NULL CHECK (phase IN ('before','after')),
    entry_id TEXT NOT NULL,
    local_day TEXT NOT NULL,
    meal TEXT NOT NULL CHECK (meal IN ('breakfast','lunch','dinner','snack')),
    portion_id TEXT NOT NULL REFERENCES portion(id),
    recorded_ms INTEGER NOT NULL,
    PRIMARY KEY (operation_id, phase, entry_id)
);
CREATE INDEX operation_portion ON operation_line(portion_id);
COMMIT;
