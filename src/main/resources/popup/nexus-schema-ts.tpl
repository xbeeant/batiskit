## xbeeant/nexus-form-engine 的 NexusSchema（带类型标注的 TypeScript 常量）。
## properties 复用 nexus-properties.tpl：JSON 风格的对象字面量在 TS 里同样合法。
import type { NexusSchema } from '@xbeeant/form-engine';

export const ${schemaName}: NexusSchema = {
  type: 'object',
  displayType: 'row',
  labelWidth: 110,
  properties: {
${properties}
  },
};
