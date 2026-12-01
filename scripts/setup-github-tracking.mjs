import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { spawnSync } from 'node:child_process';
import assert from 'node:assert/strict';

// Explicit phases make imports resumable without recreating remote resources.
const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const repo = 'Anphan0612/HCMUE_Project';
const owner = 'Anphan0612';
const title = 'HCMUE NCKH — Agile Delivery';
const plan = fs.readFileSync(path.join(root, 'docs/AGILE_SPRINT_PLAN.md'), 'utf8');
const statePath = path.join(root, 'docs/github-tracking.json');
const state = fs.existsSync(statePath)
  ? JSON.parse(fs.readFileSync(statePath, 'utf8'))
  : { repository: repo, issues: {}, milestones: {}, links: {}, configured: {} };
assert.equal(state.repository, repo);
const phase = process.argv[2] ?? 'validate';
const apply = process.argv.includes('--apply');
const json = JSON.stringify;
const save = () => fs.writeFileSync(statePath, `${JSON.stringify(state, null, 2)}\n`);

function gh(args, input) {
  const result = spawnSync('gh', args, {
    cwd: root, encoding: 'utf8', timeout: 45000,
    input: input === undefined ? undefined : JSON.stringify(input),
    maxBuffer: 10 * 1024 * 1024,
  });
  if (result.error) throw result.error;
  if (result.status !== 0) throw new Error(result.stderr || result.stdout);
  return result.stdout.trim() ? JSON.parse(result.stdout) : null;
}
function api(endpoint, method = 'GET', body) {
  return gh(['api', endpoint, '--method', method, ...(body ? ['--input', '-'] : [])], body);
}
function gql(query, variables = {}) {
  const response = gh(['api', 'graphql', '--input', '-'], { query, variables });
  if (response.errors?.length) throw new Error(JSON.stringify(response.errors));
  return response.data;
}
function mutation(name, input, selection) {
  // Only retry operations whose repeated execution cannot create duplicate resources.
  const retrySafe = ['addProjectV2ItemById', 'updateProjectV2ItemFieldValue'].includes(name);
  for (let attempt = 0; ; attempt++) {
    try {
      return gql(`mutation($input:${name[0].toUpperCase()}${name.slice(1)}Input!){${name}(input:$input){${selection}}}`, { input })[name];
    } catch (error) {
      if (!retrySafe || attempt >= 3 || !/Something went wrong|502|503|504|timed?\s*out/i.test(error.message)) throw error;
      console.log(`Transient GitHub error; retrying ${name} (${attempt + 1}/3)`);
      Atomics.wait(new Int32Array(new SharedArrayBuffer(4)), 0, 0, 3000 * (attempt + 1));
    }
  }
}
function allPages(endpoint) {
  const rows = [];
  for (let page = 1; ; page++) {
    const batch = api(`${endpoint}${endpoint.includes('?') ? '&' : '?'}per_page=100&page=${page}`);
    rows.push(...batch);
    if (batch.length < 100) return rows;
  }
}

const epics = [...plan.matchAll(/^\| (E\d{2}) \| (.+?) \| (.+?) \|$/gm)]
  .map(([, id, name, reference]) => ({ id, title: name, reference }));
const epicBySprint = {
  S1: ['E01', 'E01', 'E01', 'E01', 'E02', 'E01', 'E01', 'E01'],
  S2: ['E02', 'E02', 'E02', 'E02', 'E07', 'E08'],
  S3: ['E03', 'E05', 'E03', 'E03', 'E03', 'E03'],
  S4: ['E04', 'E04', 'E04', 'E05', 'E04', 'E04'],
  S5: ['E05', 'E06', 'E05', 'E05', 'E05', 'E08', 'E01'],
  S6: ['E07', 'E07', 'E06', 'E05', 'E06', 'E08', 'E01'],
  S7: ['E08', 'E08', 'E08', 'E08', 'E08', 'E08', 'E08'],
};
const tasks = [...plan.matchAll(/^\| (S\d+-\d+) \| (.+?) \| (.+?) \| (.+?) \|$/gm)]
  .map(([, id, name, ac, dependencies]) => {
    const sprint = id.split('-')[0];
    const epic = epicBySprint[sprint][Number(id.split('-')[1]) - 1];
    const type = id === 'S1-07' || id === 'S1-08' ? 'Spike'
      : /^(Kiểm kê|Đồng bộ|Chốt|Chuẩn hóa|Regression|Integration|Rehearsal|Chuẩn bị|Test tải|Xác nhận vận hành|Go\/No-Go|Pilot production)/.test(name)
        || ['S2-06', 'S4-06', 'S5-06', 'S6-06', 'S7-01'].includes(id) ? 'Enabler' : 'Story';
    return { id, title: name.replaceAll('**', ''), ac, dependencies, sprint, epic, type,
      priority: id === 'S6-05' ? 'P1' : 'P0',
      milestone: sprint === 'S1' ? 'M0' : Number(sprint.slice(1)) <= 5 ? 'M1' : sprint === 'S6' ? 'M2' : 'M3',
      environment: id === 'S6-07' || id === 'S7-03' || id === 'S7-06' ? 'staging, prod'
        : id === 'S7-07' ? 'prod' : 'dev, staging',
    };
  });
const taskMap = new Map(tasks.map(task => [task.id, task]));
assert.equal(epics.length, 8);
assert.equal(tasks.length, 47);
assert.equal(taskMap.size, tasks.length);

function dependencies(task) {
  const ids = new Set();
  const expanded = task.dependencies
    .replace(/S(\d+)-(\d+)[–-](\d+)(?!\d)/g, (_, sprint, first, last) =>
      Array.from({ length: Number(last) - Number(first) + 1 }, (__, i) => `S${sprint}-${String(Number(first) + i).padStart(2, '0')}`).join(', '))
    .replace(/S(\d+)[–-]S(\d+)/g, (_, first, last) =>
      tasks.filter(row => Number(row.sprint.slice(1)) >= Number(first) && Number(row.sprint.slice(1)) <= Number(last)).map(row => row.id).join(', '));
  for (const id of expanded.match(/S\d+-\d+/g) ?? []) {
    assert.ok(taskMap.has(id), `Undefined dependency ${id}`);
    // Optional provider/badge work must not block the simulated release.
    if (id !== 'S6-04' && id !== 'S6-05') ids.add(id);
  }
  if (task.dependencies.includes('quyết định S1')) ids.add('S1-02');
  return [...ids];
}
for (const task of tasks) dependencies(task);
const visiting = new Set();
const visited = new Set();
function visit(id) {
  assert.ok(!visiting.has(id), `Dependency cycle at ${id}`);
  if (visited.has(id)) return;
  visiting.add(id);
  for (const dep of dependencies(taskMap.get(id))) visit(dep);
  visiting.delete(id);
  visited.add(id);
}
tasks.forEach(task => visit(task.id));

if (phase === 'validate' || !apply) {
  console.log(JSON.stringify({ dryRun: true, epics: epics.length, tasks: tasks.length,
    bySprint: Object.fromEntries(Object.keys(epicBySprint).map(s => [s, tasks.filter(t => t.sprint === s).length])),
    dependencyEdges: tasks.reduce((sum, task) => sum + dependencies(task).length, 0),
    phases: ['bootstrap', 'epics', 'tasks S1 ... S7', 'links', 'items', 'fields', 'verify'],
  }, null, 2));
  process.exit(0);
}

const marker = id => `<!-- hcmue-backlog:${id} -->`;
function refreshIssues() {
  for (const issue of allPages(`repos/${repo}/issues?state=all`)) {
    const id = issue.body?.match(/<!-- hcmue-backlog:([A-Z0-9-]+) -->/)?.[1];
    if (id && !issue.pull_request) {
      state.issues[id] = { ...state.issues[id], number: issue.number, id: issue.node_id, databaseId: issue.id, url: issue.html_url };
    }
  }
  save();
}
function ensureIssue(item, body) {
  if (state.issues[item.id]) return;
  const labels = item.sprint
    ? [item.type.toLowerCase(), `priority:${item.priority}`, `sprint:${item.sprint}`, `epic:${item.epic}`,
      ...(['S5-07', 'S6-07'].includes(item.id) || item.sprint === 'S7' ? ['release'] : [])]
    : ['epic', `epic:${item.id}`];
  const issue = api(`repos/${repo}/issues`, 'POST', {
    title: `[${item.id}] ${item.title}`, body, labels,
    ...(item.milestone ? { milestone: state.milestones[item.milestone].number } : {}),
  });
  state.issues[item.id] = { number: issue.number, id: issue.node_id, databaseId: issue.id, url: issue.html_url };
  save();
  console.log(`Created ${item.id}: ${issue.html_url}`);
}
function issueBody(task, linked = false) {
  const checklist = text => text.split(';').map(s => `- [ ] ${s.trim()}`).join('\n');
  const dep = dependencies(task).map(id => linked ? `- ${id}: ${state.issues[id].url}` : `- ${id}`).join('\n') || '- Không có.';
  const parent = linked ? state.issues[task.epic].url : task.epic;
  return `${marker(task.id)}\n## Mục tiêu\n${task.title}\n\n## Phân loại\n- Backlog ID: ${task.id}\n- Epic: ${task.epic} — ${parent}\n- Sprint dự kiến: ${task.sprint} (2 tuần; chưa có ngày bắt đầu, chưa cam kết capacity)\n- Milestone: ${task.milestone}\n- Type: ${task.type}; Priority: ${task.priority}\n- Target Environment: ${task.environment}\n- Release Mode: simulated (tiền thật chỉ sau Gate B)\n- Estimate / Assignee: chưa chốt, điền khi refinement/planning\n${task.type === 'Spike' ? '- Timebox: tối đa 1 ngày làm việc; đầu ra là bằng chứng và quyết định.\n' : ''}\n## Acceptance criteria\n${checklist(task.ac)}\n\n## Dependencies\n${dep}\n\nYêu cầu gốc: ${task.dependencies}. ${task.dependencies.includes('S6-01–04') || task.id === 'S7-01' ? 'S6-04 (provider sandbox) và S6-05 (P1) chỉ nghiệm thu nếu được chọn; không chặn release mô phỏng. ' : ''}${task.id === 'S6-04' ? 'Nếu chưa có provider: giữ mock, ghi deferred; không tuyên bố tích hợp thật. ' : ''}\n\n## Checklist triển khai\n- [ ] Refinement: story/thiết kế/API/test case đủ DoR và vừa capacity\n- [ ] Triển khai phần UI/API/CSDL hoặc spike/runbook liên quan\n- [ ] Kiểm thử phù hợp, gồm quyền và trường hợp lỗi\n- [ ] Cập nhật tài liệu; kiểm tra dữ liệu/secret không dùng chéo môi trường\n- [ ] Review và demo staging, hoặc báo cáo tái lập cho spike/enabler\n- [ ] Gắn evidence đạt AC/DoD trước khi chuyển Done\n\n## Evidence / Blocker\nChưa thực hiện. Gắn PR, kết quả test, demo và image digest khi có; nếu blocked ghi lý do, người gỡ chặn và ngày kiểm tra lại.\n\nNguồn: docs/AGILE_SPRINT_PLAN.md, baseline 1.1 trong working tree lúc import. Không giả định file đã được push.\n`;
}
function projectFields() {
  return gql('query($id:ID!){node(id:$id){... on ProjectV2{fields(first:100){nodes{... on ProjectV2Field{id name} ... on ProjectV2SingleSelectField{id name options{id name}}}}}}}', { id: state.project.id }).node.fields.nodes;
}
function batch(operations, count = 12) {
  for (let offset = 0; offset < operations.length; offset += count) {
    const chunk = operations.slice(offset, offset + count);
    gql(`mutation{${chunk.map((operation, i) => `m${i}:${operation}`).join('\n')}}`);
    console.log(`Applied ${Math.min(offset + count, operations.length)}/${operations.length} mutations`);
  }
}

if (phase === 'bootstrap') {
  const projects = gh(['project', 'list', '--owner', owner, '--format', 'json', '--limit', '100']).projects;
  let project = projects.find(p => p.title === title);
  if (!project) project = gh(['project', 'create', '--owner', owner, '--title', title, '--format', 'json']);
  state.project = { id: project.id, number: project.number, url: project.url ?? `https://github.com/users/${owner}/projects/${project.number}` };
  save();
  const repositoryId = api(`repos/${repo}`).node_id;
  mutation('linkProjectV2ToRepository', { projectId: project.id, repositoryId }, 'repository{id}');
  mutation('updateProjectV2', { projectId: project.id, public: false,
    shortDescription: '7 sprint × 2 tuần • React/Java/PostgreSQL Docker • POC → MVP → pilot',
    readme: '# HCMUE NCKH — Agile Delivery\n\n8 epic, 47 backlog item. Mọi item ban đầu Backlog; Sprint S1–S7 là forecast chưa gắn ngày. WIP: 1 story/người. Không tự coi merge là Done.\n\nWorkflow: Backlog → Ready → In Progress → Review/Test → Done. Blocked dùng label và ghi lý do.\n\nDev/staging/prod tách DB/volume/secret. Mặc định mô phỏng tiền; chỉ bật tiền thật sau Gate B. UAT staging → approval → prod deploy → smoke → pilot.\n\nSprint là single-select để không tự đặt ngày. Estimate và Assignee chốt khi planning.\n\nNguồn: docs/AGILE_SPRINT_PLAN.md trong working tree tại lúc import; chưa tự commit/push tài liệu.\n',
  }, 'projectV2{id}');
  const labels = allPages(`repos/${repo}/labels`);
  const definitions = [
    ['epic', '5319E7'], ['story', '0E8A16'], ['enabler', '1D76DB'], ['spike', 'D4C5F9'],
    ['blocked', 'B60205'], ['release', 'FBCA04'], ['priority:P0', 'B60205'], ['priority:P1', 'D93F0B'], ['priority:P2', 'BFD4F2'],
    ...epics.map(e => [`epic:${e.id}`, '5319E7']),
    ...Object.keys(epicBySprint).map(s => [`sprint:${s}`, 'C2E0C6']),
  ];
  for (const [name, color] of definitions) {
    if (!labels.some(l => l.name === name)) api(`repos/${repo}/labels`, 'POST', { name, color });
  }
  const milestones = allPages(`repos/${repo}/milestones?state=all`);
  const milestoneTitles = ['M0 — POC khả thi', 'M1 — Core MVP nội bộ', 'M2 — Release candidate', 'M3 — MVP pilot production', 'M4 — Vận hành và mở rộng'];
  for (const name of milestoneTitles) {
    const key = name.slice(0, 2);
    const item = milestones.find(m => m.title === name) ?? api(`repos/${repo}/milestones`, 'POST', { title: name, description: 'Theo kế hoạch Agile baseline 1.1. Chưa đặt due date; nghiệm thu theo release gate, không theo ngày hết sprint.' });
    state.milestones[key] = { number: item.number, title: item.title, url: item.html_url };
    save();
  }
  let fields = projectFields();
  const status = fields.find(f => f.name === 'Status');
  assert.ok(status);
  if (!state.statusConfigured) {
    mutation('updateProjectV2Field', { fieldId: status.id,
      singleSelectOptions: ['Backlog', 'Ready', 'In Progress', 'Review/Test', 'Done'].map((name, i) => ({ name, color: ['GRAY', 'BLUE', 'YELLOW', 'PURPLE', 'GREEN'][i], description: '' })),
    }, 'projectV2Field{... on ProjectV2SingleSelectField{id}}');
    state.statusConfigured = true;
    save();
  }
  const definitionsFields = [
    ['Backlog ID', 'TEXT'], ['Sprint', 'SINGLE_SELECT', Object.keys(epicBySprint)],
    ['Priority', 'SINGLE_SELECT', ['P0', 'P1', 'P2']], ['Epic', 'SINGLE_SELECT', epics.map(e => e.id)],
    ['Work Type', 'SINGLE_SELECT', ['Epic', 'Story', 'Enabler', 'Spike', 'Bug']],
    ['Target Milestone', 'SINGLE_SELECT', ['M0', 'M1', 'M2', 'M3', 'M4']],
    ['Target Environment', 'TEXT'], ['Estimate', 'NUMBER'],
    ['Release Mode', 'SINGLE_SELECT', ['simulated', 'real-money-conditional', 'not-applicable']],
  ];
  for (const [name, dataType, options] of definitionsFields) {
    if (fields.some(f => f.name === name)) continue;
    mutation('createProjectV2Field', { projectId: project.id, name, dataType,
      ...(options ? { singleSelectOptions: options.map(option => ({ name: option, color: 'BLUE', description: '' })) } : {}),
    }, 'projectV2Field{... on ProjectV2Field{id} ... on ProjectV2SingleSelectField{id}}');
  }
  fields = projectFields();
  state.fields = Object.fromEntries(fields.filter(f => f.name).map(f => [f.name, f]));
  save();
  let views = gql('query($id:ID!){node(id:$id){... on ProjectV2{views(first:30){nodes{id name number layout filter}}}}}', { id: project.id }).node.views.nodes;
  const visibleFieldIds = ['Title', 'Status', 'Sprint', 'Priority', 'Epic', 'Work Type', 'Target Milestone', 'Assignees', 'Estimate'].map(name => state.fields[name]?.id).filter(Boolean);
  const viewsToCreate = [
    ['Kanban', 'BOARD_LAYOUT', '-label:epic'],
    ['Sprint 1', 'BOARD_LAYOUT', 'sprint:S1 -label:epic'],
    ['Product Backlog', 'TABLE_LAYOUT', '-label:epic'],
    ['Sprint Forecast', 'TABLE_LAYOUT', '-label:epic'],
    ['Blocked', 'BOARD_LAYOUT', 'label:blocked'],
    ['Release Readiness', 'TABLE_LAYOUT', 'label:release'],
    ['Epics', 'TABLE_LAYOUT', 'label:epic'],
  ];
  for (const [name, layout, filter] of viewsToCreate) {
    let view = views.find(v => v.name === name);
    if (!view) {
      const data = gql('mutation($input:CreateProjectV2ViewInput!){createProjectV2View(input:$input){projectV2View{id name number layout}}}',
        { input: { projectId: project.id, name, layout, configuration: { visibleFieldIds } } });
      view = data.createProjectV2View.projectV2View;
    }
    mutation('updateProjectV2View', { viewId: view.id, filter, configuration: { visibleFieldIds } }, 'projectV2View{id}');
  }
  state.views = gql('query($id:ID!){node(id:$id){... on ProjectV2{views(first:30){nodes{id name number layout filter groupByFields(first:10){nodes{... on ProjectV2Field{id name} ... on ProjectV2SingleSelectField{id name}}}}}}}}', { id: project.id }).node.views.nodes;
  save();
  console.log(`Project ready: ${state.project.url}`);
} else if (phase === 'epics') {
  refreshIssues();
  for (const epic of epics) ensureIssue(epic, `${marker(epic.id)}\n## Epic\n${epic.title}\n\nTham chiếu: ${epic.reference}.\n\n## Nghiệm thu\n- Các issue con đạt AC/DoD có evidence; không hoàn thành chỉ vì có UI.\n- Task P1/conditional chưa thực hiện được ghi rõ, không tự tính là xong.\n- Không tự chuyển Done khi merge.\n\n## Backlog\nDanh sách issue con được liên kết sau khi import task.\n\nNguồn: docs/AGILE_SPRINT_PLAN.md, baseline 1.1.\n`);
} else if (phase === 'tasks') {
  refreshIssues();
  const sprint = process.argv.find(arg => /^S[1-7]$/.test(arg));
  assert.ok(sprint, 'Choose a sprint S1..S7');
  for (const task of tasks.filter(t => t.sprint === sprint)) ensureIssue(task, issueBody(task));
} else if (phase === 'links') {
  refreshIssues();
  for (const task of tasks) {
    assert.ok(state.issues[task.id], `Missing ${task.id}`);
    if (!state.links[`body:${task.id}`]) {
      api(`repos/${repo}/issues/${state.issues[task.id].number}`, 'PATCH', { body: issueBody(task, true) });
      state.links[`body:${task.id}`] = true;
      save();
    }
    if (!state.links[`parent:${task.id}`]) {
      const parent = gql('query($id:ID!){node(id:$id){... on Issue{parent{id}}}}', { id: state.issues[task.id].id }).node.parent;
      if (!parent) mutation('addSubIssue', { issueId: state.issues[task.epic].id, subIssueId: state.issues[task.id].id }, 'issue{id}');
      else assert.equal(parent.id, state.issues[task.epic].id, `Different parent for ${task.id}`);
      state.links[`parent:${task.id}`] = true;
      save();
    }
    const existing = gql('query($id:ID!){node(id:$id){... on Issue{blockedBy(first:100){nodes{id}}}}}', { id: state.issues[task.id].id }).node.blockedBy.nodes.map(n => n.id);
    const operations = dependencies(task).filter(id => !existing.includes(state.issues[id].id)).map(id =>
      `addBlockedBy(input:{issueId:${json(state.issues[task.id].id)},blockingIssueId:${json(state.issues[id].id)}}){clientMutationId}`);
    batch(operations);
    console.log(`Linked ${task.id}`);
  }
  for (const epic of epics) {
    if (state.links[`body:${epic.id}`]) continue;
    const children = tasks.filter(t => t.epic === epic.id).map(t => `- [ ] ${t.id}: ${state.issues[t.id].url}`).join('\n');
    api(`repos/${repo}/issues/${state.issues[epic.id].number}`, 'PATCH', { body: `${marker(epic.id)}\n## Epic\n${epic.title}\n\nTham chiếu: ${epic.reference}.\n\n## Issue con\n${children}\n\n## Nghiệm thu\nTừng issue con đạt AC/DoD và có evidence; ghi rõ phần optional/deferred. Dùng sub-issue progress để theo dõi, không tự đánh dấu hoàn thành.\n\nProject: ${state.project.url}\nNguồn: docs/AGILE_SPRINT_PLAN.md, baseline 1.1.\n` });
    state.links[`body:${epic.id}`] = true;
    save();
  }
} else if (phase === 'items') {
  const projectItems = gql('query($id:ID!){node(id:$id){... on ProjectV2{items(first:100){nodes{id content{... on Issue{id}}}}}}}', { id: state.project.id }).node.items.nodes;
  for (const item of [...epics, ...tasks]) {
    const issue = state.issues[item.id];
    assert.ok(issue, `Missing ${item.id}`);
    const existing = projectItems.find(i => i.content?.id === issue.id);
    const projectItem = existing ?? mutation('addProjectV2ItemById', { projectId: state.project.id, contentId: issue.id }, 'item{id}').item;
    issue.projectItemId = projectItem.id;
    save();
    console.log(`Project item ${item.id}`);
  }
} else if (phase === 'fields') {
  state.fields = Object.fromEntries(projectFields().filter(f => f.name).map(f => [f.name, f]));
  for (const item of [...epics, ...tasks]) {
    if (state.configured[item.id]) continue;
    const values = {
      Status: 'Backlog', 'Backlog ID': item.id, Epic: item.epic ?? item.id,
      'Work Type': item.type ?? 'Epic', 'Release Mode': item.sprint ? 'simulated' : 'not-applicable',
      ...(item.sprint ? { Sprint: item.sprint, Priority: item.priority, 'Target Milestone': item.milestone, 'Target Environment': item.environment } : {}),
    };
    const ops = Object.entries(values).map(([name, value]) => {
      const field = state.fields[name];
      assert.ok(field, `Missing field ${name}`);
      const fieldValue = field.options ? `singleSelectOptionId:${json(field.options.find(o => o.name === value)?.id)}` : `text:${json(value)}`;
      assert.ok(!fieldValue.includes('undefined'));
      return `updateProjectV2ItemFieldValue(input:{projectId:${json(state.project.id)},itemId:${json(state.issues[item.id].projectItemId)},fieldId:${json(field.id)},value:{${fieldValue}}}){projectV2Item{id}}`;
    });
    batch(ops);
    state.configured[item.id] = true;
    save();
    console.log(`Configured ${item.id}`);
  }
} else if (phase === 'verify') {
  const result = gql('query($id:ID!){node(id:$id){... on ProjectV2{title url public items(first:100){totalCount nodes{id fieldValues(first:30){nodes{... on ProjectV2ItemFieldSingleSelectValue{name field{... on ProjectV2SingleSelectField{name}}} ... on ProjectV2ItemFieldTextValue{text field{... on ProjectV2Field{name}}}}} content{... on Issue{id number title state parent{id} blockedBy(first:100){nodes{id}}}}}} views(first:30){nodes{name number layout filter groupByFields(first:10){nodes{... on ProjectV2SingleSelectField{name}}}}}}}}', { id: state.project.id }).node;
  assert.equal(result.items.totalCount, 55);
  for (const item of result.items.nodes) {
    assert.equal(item.content.state, 'OPEN');
    const values = item.fieldValues.nodes.filter(v => v.field);
    assert.equal(values.find(v => v.field.name === 'Status')?.name, 'Backlog');
    const id = values.find(v => v.field.name === 'Backlog ID')?.text;
    assert.ok(state.issues[id]);
    if (taskMap.has(id)) {
      const task = taskMap.get(id);
      assert.equal(values.find(v => v.field.name === 'Sprint')?.name, task.sprint);
      assert.equal(item.content.parent.id, state.issues[task.epic].id);
      const blockers = new Set(item.content.blockedBy.nodes.map(n => n.id));
      for (const dep of dependencies(task)) assert.ok(blockers.has(state.issues[dep].id), `Missing blocker ${id} -> ${dep}`);
    }
  }
  const kanban = result.views.nodes.find(v => v.name === 'Kanban');
  assert.equal(kanban.layout, 'BOARD_LAYOUT');
  state.verified = { at: new Date().toISOString(), taskCount: tasks.length, epicCount: epics.length, itemCount: result.items.totalCount, views: result.views.nodes };
  save();
  console.log(JSON.stringify({ project: result.url, public: result.public, items: result.items.totalCount, verified: true, views: result.views.nodes }, null, 2));
} else {
  throw new Error(`Unknown phase ${phase}`);
}
