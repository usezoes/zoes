import { Schema } from "effect";

export const CAP_DESKTOP_SETTINGS = "desktop-settings.v1";

const SettingOp = Schema.Literal("list", "set", "reset");

export const Setting = Schema.Struct({
  key: Schema.String,
  section: Schema.String,
  group: Schema.String,
  label: Schema.String,
  hint: Schema.optional(Schema.String),
  kind: Schema.Literal("switch", "choice", "number", "text"),
  value: Schema.String,
  default: Schema.String,
  options: Schema.optional(Schema.Array(Schema.String)),
  range: Schema.optional(Schema.Struct({ min: Schema.Int, max: Schema.Int, step: Schema.Int, unit: Schema.optional(Schema.String) })),
  /** It decides what agents may do, what programs run or what leaves the machine, so an agent can't change it. */
  userOnly: Schema.optional(Schema.Boolean),
});

const SettingResult = Schema.Struct({
  type: Schema.Literal("setting.result"),
  id: Schema.String,
  settings: Schema.optional(Schema.Array(Setting)),
  error: Schema.optional(Schema.String),
});

export const SettingsClient = [
  Schema.Struct({
    type: Schema.Literal("setting.request"),
    id: Schema.String,
    op: SettingOp,
    key: Schema.optional(Schema.String),
    value: Schema.optional(Schema.String),
  }),
  SettingResult,
] as const;

export const SettingsServer = [
  Schema.Struct({
    type: Schema.Literal("setting.request"),
    id: Schema.String,
    op: SettingOp,
    key: Schema.optional(Schema.String),
    value: Schema.optional(Schema.String),
    byAgent: Schema.optional(Schema.Boolean),
  }),
  SettingResult,
] as const;
