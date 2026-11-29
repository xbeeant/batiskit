## xbeeant/nexus-form-engine 的 NexusSchema（纯 JSON）。
## properties 由 nexus-properties.tpl 渲染后注入，调整字段结构请改那个文件。
{
  "type": "object",
  "displayType": "row",
  "labelWidth": 110,
  "properties": {
${properties}
  }
}
