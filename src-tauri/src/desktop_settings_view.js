function desktopSettingsView(icons) {
 const site='https://www.omni-x.co.in';
 const links={
  settings:site+'/settings',
  workspace:site+'/settings/workspace',
  profile:site+'/settings/profile',
  terms:site+'/settings/terms'
 };
 const escape=value=>String(value).replaceAll('&','&amp;').replaceAll('<','&lt;').replaceAll('>','&gt;').replaceAll('"','&quot;');
 const graphic=name=>icons[name]||'';
 const control=(label,action,icon='',appearance='plain',only=false)=>`<button type="button" class="${appearance}${only?' icon':''}" data-action="${escape(action)}"${only?` aria-label="${escape(label)}" title="${escape(label)}"`:''}>${graphic(icon)}${only?'':escape(label)}</button>`;
 const external=(label,target)=>`<a class="settings-link" href="${links[target]}" target="_blank" rel="noopener noreferrer">${escape(label)}${graphic('ExternalLink')}</a>`;
 const read=(title,help,value,action='')=>`<div class="setting-row"><div class="setting-copy"><h3>${escape(title)}</h3>${help?`<small>${escape(help)}</small>`:''}</div><div class="setting-value">${value}${action}</div></div>`;
 const title=(name,description)=>`<header class="setting-title"><h2>${escape(name)}</h2><p>${escape(description)}</p></header>`;
 function initials(name){
  const graphemes = typeof Intl.Segmenter === 'function' ? new Intl.Segmenter() : null;
  return name.trim().split(/\s+/, 2).map(word => {
   if (!graphemes) return Array.from(word.normalize('NFC'))[0];
   const [first] = graphemes.segment(word);
   return first?.segment;
  }).join('').toUpperCase();
 }
 const themes=['System','Light','Dark'];
 function profile(data){
  const avatar=data.photo?`<img class="profile-picture" alt="" src="${escape(data.photo)}">`:`<span class="profile-picture initials" aria-hidden="true">${escape(initials(data.name))}</span>`;
  const nameValue=data.editing
   ?`<form id="native-name" class="inline-name"><input type="text" id="native-display-name" aria-label="Display name" value="${escape(data.name)}" required maxlength="80"><button type="submit" class="primary">Save</button>${control('Cancel','profile-cancel')}</form>`
   :`<span class="profile-value">${escape(data.name)}</span>`+control('Edit name','profile-edit','SquarePen');
  return title('Your personal info','The details that help people recognize you across Omnix.')+
   `<section class="profile-identity">${avatar}<div class="grow profile-intro"><h3>${escape(data.name)}</h3><p>Your profile is visible to people in your workspaces.</p></div><div class="profile-actions">${control('Edit photo','profile-photo','Camera','')}${data.photo?control('Reset photo','profile-reset-photo','RefreshCw','plain',true):''}</div><input id="native-photo" aria-label="Profile photo" type="file" accept="image/*" hidden></section>`+
   `<section class="settings-rows" aria-label="Personal information">${read('Name','How you appear to your teammates',nameValue)}${read('Username','Reserved handle',`<span class="profile-value handle">${escape(data.handle)}</span>`,control('Copy handle','profile-copy','Copy','plain',true))}${read('Email','Your account email',`<span class="profile-value">${escape(data.email)}</span>`)}</section>`;
 }
 function workspace(current){
  const { name, organization } = current;
  return title('Workspace','See the workspace you’re currently using in Omnix.')+
   `<section class="settings-rows" aria-label="Current workspace"><div class="setting-row workspace-identity"><span class="icon-bubble">${graphic('Folder')}</span><div class="grow"><h3>${escape(name)}</h3>${organization ? '<p>'+escape(organization)+'</p>' : ''}</div><span class="badge info">Current workspace</span></div>${read('Manage workspace','Workspace details and access also appear on the web.',external('Open workspace settings','workspace'))}</section>`;
 }
 function appearance(data){
  const toggle=(label,key)=>`<input type="checkbox" class="setting-switch" role="switch" aria-label="${label}" data-native-pref="${key}" ${data[key]?'checked':''}>`;
  return title('Appearance','Choose how the app feels on this device.')+
   `<section class="settings-rows" aria-label="Interface preferences">${read('Compact chat history','Use less space in the conversation list.',toggle('Compact chat history','compact'))}${read('Reduce motion','Use instant transitions throughout Omnix.',toggle('Reduce motion','reduce'))}</section>`;
 }
 function theme(data){
  return title('Themes','Choose a color theme for this device.')+`<fieldset class="theme-options"><legend class="visually-hidden">Color theme</legend>${themes.map(name=>`<label class="theme-option"><input type="radio" name="native-theme" value="${name}" ${name===data.theme?'checked':''}><span class="theme-preview ${name.toLowerCase()}" aria-hidden="true"><i></i><span><i></i><i></i></span></span><span class="row">${name===data.theme?graphic('Check'):graphic(name==='System'?'Monitor':name==='Light'?'Sun':'Moon')}${name}</span></label>`).join('')}</fieldset><p class="settings-caption">System follows your device’s light or dark appearance.</p>`;
 }
 function terms(){
  return title('Terms','Read Omnix policies and acceptable use.')+`<section class="settings-rows" aria-label="Terms">${read('Terms & policies','Account access, workspace data, AI responses, and acceptable use.',external('Read on the web','terms'))}</section>`;
 }
 function panel({section,data,workspace:workspaceName}){
  const pages={'Personal info':()=>profile(data),Workspace:()=>workspace(workspaceName),Appearance:()=>appearance(data),Themes:()=>theme(data),Terms:terms};
  return `<section class="native-settings-panel">${pages[section]()}<footer class="settings-website">${external('Manage other settings on the web','settings')}</footer></section>`;
 }
 return { panel };
}
