// Keep building and phase identifiers even when the surrounding wording differs.
const digits = '零一二三四五六七八九'
function core(name) {
  return (name || '').normalize('NFKC').toLowerCase()
    .replace(/(?:19|20)\d{2}\s*年度?/g, '')
    .replace(/([a-z0-9])\s*#/g, '$1号')
    .replace(/[^\p{L}\p{N}]/gu, '')
    .replace(/(?:维护保养|维保|消防设施|消防安全|建筑消防|消防|技术服务|检测|评估|评定|合同书?|协议书?|报告书?|项目|工程|服务|股份有限公司|有限责任公司|有限公司)/g, '')
    .replace(/其他$/, '')
    .replace(/第?([零一二三四五六七八九]|\d+)(?=期|号|栋|幢|座|区)/g,
      (_,n)=>String(digits.includes(n) ? digits.indexOf(n) : Number(n)))
    .replace(/([a-z0-9])(?:号[楼栋幢]?|栋|幢)/g, '$1楼')
}

// Compute edit distance and longest common subsequence with linear storage.
function alignment(a,b) {
  const distance = Array.from({length:b.length+1},(_,i)=>i)
  const sequence = new Uint16Array(b.length+1)
  for (let i=1;i<=a.length;i++) {
    let diagonal=i-1, previous=0
    distance[0]=i
    for (let j=1;j<=b.length;j++) {
      const above=distance[j], prefix=sequence[j]
      if (a[i-1]===b[j-1]) {
        distance[j]=diagonal
        sequence[j]=previous+1
      } else {
        distance[j]=1+Math.min(diagonal,above,distance[j-1])
        sequence[j]=Math.max(prefix,sequence[j-1])
      }
      diagonal=above
      previous=prefix
    }
  }
  return {edits:distance[b.length],ordered:sequence[b.length]}
}

function similarity(a,b) {
  if (a.length>b.length) return similarity(b,a)
  if (a.length<2) return 0
  if (a===b) return 100
  const ratio=a.length/b.length
  let score
  if (b.includes(a)) score=65+30*ratio
  else {
    const counts=new Map()
    for (const char of a) counts.set(char,(counts.get(char)||0)+1)
    let shared=0
    for (const char of b) {
      if (counts.get(char)>0) {
        counts.set(char,counts.get(char)-1)
        shared++
      }
    }
    if (shared<2 || shared/a.length<0.45) return 0
    const {edits,ordered}=alignment(a,b)
    const coverage=ordered/a.length
    const overlap=2*shared/(a.length+b.length)
    score=Math.max(
      100*(1-edits/b.length),
      // Abbreviations, including omitted words in the middle.
      ordered>=3 ? coverage*(55+35*ratio) : 0,
      // Reordered words and short names containing a typo.
      overlap*65+coverage*25
    )
    if (score<55) return 0
  }
  const ids=text=>text.match(/(?:\d+|[a-z])(?:期|楼|座|区)/g)?.join(',')
  const left=ids(a), right=ids(b)
  if (left && right && left!==right) score=Math.min(score,54)
  return Math.round(score)
}

export function similarProjects(name, projects, type) {
  const key=core(name)
  if (key.length<2) return []
  const matches=[]
  for (const project of projects) {
    if (!String(project.service_types||project.service_type||'').split(',').includes(type)) continue
    const score=similarity(key,core(project.name))
    if (score) matches.push({project,score})
  }
  return matches.sort((a,b)=>b.score-a.score).slice(0,8)
    .map(({project,score})=>({...project,matchScore:score}))
}

export function matchSummary(matches, canRead) {
  if (!canRead) return '无权查看已有项目，未进行重复检查。'
  if (!matches.length) return '未发现相似项目。'
  const lines = matches.slice(0,3).map(p=>p.project_no+' · '+p.name+'（相似度 '+p.matchScore+'%）')
  return ['请核对以下相似项目，避免重复编号', ...lines].join('\n')
}
