import {zipSync,strToU8} from 'fflate'
import terms from './maintenanceTerms.js'

export function uppercase(value){
 const cents=Math.round(value*100)
 const yuan=Math.floor(cents/100),jiao=Math.floor(cents/10)%10,fen=cents%10
 const digits='零壹贰叁肆伍陆柒捌玖'
 let result='',zero=false
 for(const [index,digit] of [...String(yuan)].entries()){
  const pos=String(yuan).length-index-1
  if(+digit){
   if(zero && result)result+='零'
   result+=digits[digit]+'拾佰仟'.charAt(pos%4-1)
   zero=false
  }else zero=true
  if(pos && pos%4===0 && Math.floor(yuan/10**pos)%10000)result+=pos===8?'亿':'万'
 }
 return (result||'零')+'元'+(jiao?digits[jiao]+'角':fen&&yuan?'零':'')+(fen?digits[fen]+'分':'整')
}

const title='消防技术服务（维护保养）合同'
export function draft(f){
 const data={...f,amount:Number(f.amount).toFixed(2),upper:uppercase(f.amount)}
 return [
  '合同编号：'+f.no,'','',title,'','','项目名称：'+f.project,'',
  '委托方（甲方）：'+f.client,'','受托方（乙方）：'+f.company,'',
  '签订时间：'+f.signed,'签订地点：'+f.place,
  '消防技术服务合同','委托方（甲方）：'+f.client,
  '统一社会信用代码：'+f.code,'住所地：'+f.address,'法定代表人：'+f.legal,
  '项目负责人：'+f.contact+'　联系方式：'+f.phone,'通讯地址：'+(f.mail||f.address),
  '电话、传真及邮箱：'+f.info,'','受托方（乙方）：'+f.company,
  '住所地及通讯地址：'+f.office,'法定代表人：'+f.director,
  '技术负责人及注册工程师资格证编号：'+f.tech,
  '项目负责人及注册工程师资格证编号：'+f.manager,'联系方式：'+f.tel,
  '电话、传真及邮箱：'+f.officeInfo,
  terms.replace(/\{(\w+)\}/g,(_,key)=>data[key]||'').replace(/\n+/g,'\n'),
  ...['甲方：'+f.client,'乙方：'+f.company].flatMap(p=>['',p+'（盖章）','法定代表人或委托代理人：　　　　　　（盖章或签字）','　　　　　　　　　　　年　　月　　日'])
 ].join('\n')
}

export function word(text){
 const paragraphs=text.split('\n').map(line=>{
  const heading=line===title||line==='消防技术服务合同'
  const safe=line.replace(/[\u0000-\u0008\u000b-\u001f]/g,'').replaceAll('&','&amp;').replaceAll('<','&lt;').replaceAll('>','&gt;')
  return `<w:p><w:pPr>${line==='消防技术服务合同'?'<w:pageBreakBefore/>':''}<w:spacing w:after="90" w:line="420"/>${heading?'<w:jc w:val="center"/>':''}</w:pPr><w:r><w:rPr><w:rFonts w:eastAsia="宋体"/>${heading||/^第.+?条/.test(line)?'<w:b/>':''}<w:sz w:val="${heading?36:24}"/></w:rPr><w:t xml:space="preserve">${safe}</w:t></w:r></w:p>`
 }).join('')
 return zipSync({
  '[Content_Types].xml':strToU8('<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/></Types>'),
  '_rels/.rels':strToU8('<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/></Relationships>'),
  'word/document.xml':strToU8(`<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body>${paragraphs}<w:sectPr><w:pgSz w:w="11906" w:h="16838"/><w:pgMar w:top="1440" w:bottom="1440" w:left="1440" w:right="1440" w:header="720" w:footer="720" w:gutter="0"/></w:sectPr></w:body></w:document>`)
 })
}
