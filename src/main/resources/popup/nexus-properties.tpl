## nexus-form-engine schema 的 properties 字段块，被 nexus-schema.tpl / nexus-schema-ts.tpl 共用。
## 字段节点严格按 DataFieldSchema：type / widget / title / format / required / max / pattern / placeholder。
## 布局节点（card）的 key 不进 formData 数据路径，这是 nexus-form-engine 的硬约束。
#if($cardLayout)
#foreach($t in $tables)
    ${t.keyJson}: {
      "widget": "",
      "type": "card",
      "title": ${t.titleJson},
      "properties": {
#foreach($c in $t.columns)
        ${c.keyJson}: {
          "type": ${c.nexusTypeJson},
          "widget": ${c.widgetJson},
          "title": ${c.titleJson},
#if($c.formatJson != "")
          "format": ${c.formatJson},
#end
#if($validation && $c.required)
          "required": true,
#end
#if($c.maxJson != "")
          "max": $c.maxJson,
#end
#if($c.patternJson != "")
          "pattern": ${c.patternJson},
#end
          "placeholder": ${c.placeholderJson}
        }#if(!$c.last),#end
#end
      }
    }#if(!$t.last),#end
#end
#else
#foreach($c in $flatColumns)
    ${c.keyJson}: {
      "type": ${c.nexusTypeJson},
      "widget": ${c.widgetJson},
      "title": ${c.titleJson},
#if($c.formatJson != "")
      "format": ${c.formatJson},
#end
#if($validation && $c.required)
      "required": true,
#end
#if($c.maxJson != "")
      "max": $c.maxJson,
#end
#if($c.patternJson != "")
      "pattern": ${c.patternJson},
#end
      "placeholder": ${c.placeholderJson}
    }#if(!$c.last),#end
#end
#end
