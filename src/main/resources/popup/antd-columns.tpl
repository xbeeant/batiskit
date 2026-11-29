## Ant Design Table / ProTable columns —— 弹窗专用输出模板。
## 模型由 FrontendModel.build 提供：tables[i].columns[j] 带 titleJs/keyJs/tsType/valueType/renderExpr 等。
## 改这个文件即可调整弹窗里复制出来的 columns 定义，不影响工程文件生成模板。
#if($typescript)
#if($proTable)
import type { ProColumns } from '@ant-design/pro-components';
#else
import type { ColumnsType } from 'antd/es/table';
#end

#end
#foreach($t in $tables)
#if($typescript && $includeRecord)
interface ${t.recordName} {
#foreach($c in $t.columns)
  ${c.key}: ${c.tsType}#if($c.nullable) | null#end;
#end
}

#end
#if($typescript)
export const ${t.constName}: ${t.typeName}<${t.recordType}> = [
#else
export const ${t.constName} = [
#end
#foreach($c in $t.columns)
  {
    title: ${c.titleJs},
    dataIndex: ${c.keyJs},
    key: ${c.keyJs},
#if($proTable && $c.valueType != "")
    valueType: ${c.valueTypeJs},
#end
#if($proTable && $c.boolean)
    valueEnum: { true: { text: '是' }, false: { text: '否' } },
#end
#if($sorter && $c.sortable)
    sorter: true,
#end
#if($renderEmpty && $c.renderExpr != "")
    render: #if($typescript)(value: ${c.tsType}#if($c.nullable) | null#end)#else(value)#end => ${c.renderExpr},
#end
  }#if(!$c.last),#end
#end
];
#if(!$t.last)

#end
#end
