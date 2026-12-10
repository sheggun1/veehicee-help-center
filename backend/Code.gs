/**
 * Veehicee Remote Assist — Apps Script backend
 * Run setupVeehiceeRemoteAssist() once as the project owner.
 * Deploy as a Web App (Execute as: Me; access: Anyone).
 *
 * This API manages sessions and private Drive file storage.
 * WebRTC media must continue to flow peer-to-peer; Apps Script is not a media server.
 */

const APP = {
  VERSION: '1.1.0',
  SESSION_MINUTES: 30,
  SIGNAL_TTL_SECONDS: 120,
  MAX_SIGNAL_BYTES: 48000,
  MAX_FILE_BYTES: 5 * 1024 * 1024,
  PROP_SHEET_ID: 'VRA_SPREADSHEET_ID',
  PROP_FOLDER_ID: 'VRA_DRIVE_FOLDER_ID',
  SHEETS: {
    Sessions: ['SessionId', 'Code', 'HostTokenHash', 'GuestTokenHash', 'Status', 'CreatedAt', 'ExpiresAt', 'EndedAt', 'HostLabel', 'GuestLabel'],
    Activity: ['Timestamp', 'SessionId', 'Event', 'Actor'],
    Files: ['Timestamp', 'SessionId', 'FileId', 'Name', 'MimeType', 'SizeBytes', 'UploadedBy'],
    Signals: ['SignalId', 'SessionId', 'Sender', 'Recipient', 'Payload', 'CreatedAt', 'ExpiresAt']
  }
};

function setupVeehiceeRemoteAssist() {
  const props = PropertiesService.getScriptProperties();
  let ss;
  const existingId = props.getProperty(APP.PROP_SHEET_ID);
  if (existingId) {
    try { ss = SpreadsheetApp.openById(existingId); } catch (e) {}
  }
  if (!ss) {
    ss = SpreadsheetApp.create('Veehicee Remote Assist Data');
    props.setProperty(APP.PROP_SHEET_ID, ss.getId());
  }
  Object.keys(APP.SHEETS).forEach(function(name) {
    let sheet = ss.getSheetByName(name);
    if (!sheet) sheet = ss.insertSheet(name);
    if (sheet.getLastRow() === 0) {
      sheet.appendRow(APP.SHEETS[name]);
      sheet.setFrozenRows(1);
    }
  });
  const defaultSheet = ss.getSheetByName('Sheet1');
  if (defaultSheet && ss.getSheets().length > 1 && defaultSheet.getLastRow() === 0) {
    ss.deleteSheet(defaultSheet);
  }

  let folderId = props.getProperty(APP.PROP_FOLDER_ID);
  let folder;
  if (folderId) {
    try { folder = DriveApp.getFolderById(folderId); } catch (e) {}
  }
  if (!folder) {
    folder = DriveApp.createFolder('Veehicee Remote Assist Files');
    props.setProperty(APP.PROP_FOLDER_ID, folder.getId());
  }
  return {
    ok: true,
    version: APP.VERSION,
    spreadsheetUrl: ss.getUrl(),
    driveFolderUrl: folder.getUrl(),
    message: 'Setup complete. Keep the spreadsheet and Drive folder private.'
  };
}

function doGet(e) {
  const action = e && e.parameter ? String(e.parameter.action || 'health') : 'health';
  if (action === 'health') return output_({ok:true, app:'Veehicee Remote Assist API', version:APP.VERSION});
  if (action === 'sessionStatus') {
    const result = getSessionStatus_(String(e.parameter.code || '').trim().toUpperCase());
    return output_(result);
  }
  return output_({ok:false, error:'Unsupported GET action.'});
}

function doPost(e) {
  try {
    const raw = e && e.postData && e.postData.contents ? e.postData.contents : '{}';
    const request = JSON.parse(raw);
    const action = String(request.action || '');
    let result;
    switch (action) {
      case 'createSession': result = createSession_(request); break;
      case 'joinSession': result = joinSession_(request); break;
      case 'endSession': result = endSession_(request); break;
      case 'logActivity': result = logActivity_(request); break;
      case 'uploadFile': result = uploadFile_(request); break;
      case 'sendSignal': result = sendSignal_(request); break;
      case 'pollSignals': result = pollSignals_(request); break;
      default: result = {ok:false, error:'Unsupported action.'};
    }
    return output_(result);
  } catch (err) {
    return output_({ok:false, error:err && err.message ? err.message : 'Request failed.'});
  }
}

function createSession_(request) {
  const lock = LockService.getScriptLock();
  lock.waitLock(10000);
  try {
    const sheet = sheet_('Sessions');
    let code = '';
    for (let i = 0; i < 8; i++) {
      code = randomCode_();
      if (!findSessionByCode_(code)) break;
      code = '';
    }
    if (!code) throw new Error('Could not allocate a session code. Try again.');
    const sessionId = Utilities.getUuid();
    const hostToken = randomToken_();
    const now = new Date();
    const expires = new Date(now.getTime() + APP.SESSION_MINUTES * 60000);
    sheet.appendRow([sessionId, code, hash_(hostToken), '', 'WAITING', now, expires, '', cleanLabel_(request.label), '']);
    activity_(sessionId, 'SESSION_CREATED', 'HOST');
    return {ok:true, sessionId:sessionId, code:code, sessionToken:hostToken, expiresAt:expires.toISOString(), expiresInMinutes:APP.SESSION_MINUTES, iceServers:iceServers_(sessionId)};
  } finally {
    lock.releaseLock();
  }
}

function joinSession_(request) {
  const code = String(request.code || '').trim().toUpperCase();
  if (!/^[A-HJ-NP-Z2-9]{6}$/.test(code)) throw new Error('Enter a valid six-character session code.');
  const lock = LockService.getScriptLock();
  lock.waitLock(10000);
  try {
    const found = findSessionByCode_(code);
    if (!found) throw new Error('Session not found. Check the code.');
    const row = found.values;
    if (row[4] !== 'WAITING' && row[4] !== 'ACTIVE') throw new Error('This session is no longer available.');
    if (new Date(row[6]).getTime() < Date.now()) {
      updateSessionCell_(found.row, 5, 'EXPIRED');
      throw new Error('This session code has expired.');
    }
    if (row[3]) throw new Error('Someone has already joined this session.');
    const guestToken = randomToken_();
    const sheet = sheet_('Sessions');
    sheet.getRange(found.row, 4).setValue(hash_(guestToken));
    sheet.getRange(found.row, 5).setValue('ACTIVE');
    sheet.getRange(found.row, 10).setValue(cleanLabel_(request.label));
    activity_(row[0], 'GUEST_JOINED', 'GUEST');
    return {ok:true, sessionId:row[0], sessionToken:guestToken, status:'ACTIVE', expiresAt:new Date(row[6]).toISOString(), iceServers:iceServers_(row[0])};
  } finally {
    lock.releaseLock();
  }
}

function endSession_(request) {
  const lock = LockService.getScriptLock();
  lock.waitLock(10000);
  try {
    const session = authorizeSession_(request.sessionId, request.sessionToken, true);
    if (session.values[4] === 'ENDED') return {ok:true, status:'ENDED'};
    updateSessionCell_(session.row, 5, 'ENDED');
    sheet_('Sessions').getRange(session.row, 8).setValue(new Date());
    activity_(session.values[0], 'SESSION_ENDED', 'PARTICIPANT');
    return {ok:true, status:'ENDED'};
  } finally {
    lock.releaseLock();
  }
}

function logActivity_(request) {
  const session = authorizeSession_(request.sessionId, request.sessionToken);
  const event = String(request.event || '').replace(/[^A-Z0-9_ -]/gi, '').slice(0, 60);
  if (!event) throw new Error('Activity event is required.');
  activity_(session.values[0], event, 'PARTICIPANT');
  return {ok:true};
}

function uploadFile_(request) {
  const session = authorizeSession_(request.sessionId, request.sessionToken);
  const name = String(request.name || 'shared-file').replace(/[\\/:*?"<>|]/g, '_').slice(0, 120);
  const mime = String(request.mimeType || 'application/octet-stream').slice(0, 120);
  const base64 = String(request.base64 || '');
  if (!base64 || base64.length > Math.ceil(APP.MAX_FILE_BYTES * 4 / 3) + 16) {
    throw new Error('File is empty or exceeds the 5 MB limit.');
  }
  const bytes = Utilities.base64Decode(base64);
  if (bytes.length > APP.MAX_FILE_BYTES) throw new Error('File exceeds the 5 MB limit.');
  const blob = Utilities.newBlob(bytes, mime, name);
  const folder = DriveApp.getFolderById(PropertiesService.getScriptProperties().getProperty(APP.PROP_FOLDER_ID));
  const file = folder.createFile(blob);
  // Files remain private in the owner's Drive. Do not enable link sharing by default.
  sheet_('Files').appendRow([new Date(), session.values[0], file.getId(), name, mime, bytes.length, 'SESSION_PARTICIPANT']);
  activity_(session.values[0], 'FILE_UPLOADED', 'PARTICIPANT');
  return {ok:true, fileId:file.getId(), name:name, sizeBytes:bytes.length, note:'Stored privately in the Veehicee Drive folder.'};
}


/**
 * Short-lived WebRTC signalling relay. Payloads are SDP/ICE only; never media.
 * The sender/recipient roles are derived from the session token, not trusted
 * from client input. Messages are deleted after retrieval or expiry.
 */
function sendSignal_(request) {
  const session = authorizeSession_(request.sessionId, request.sessionToken);
  const sender = tokenRole_(session.values, request.sessionToken);
  const recipient = sender === 'HOST' ? 'GUEST' : 'HOST';
  const signal = request.payload || {};
  if (['offer','answer','candidate'].indexOf(String(signal.type || '')) < 0) throw new Error('Unsupported signalling message type.');
  if (signal.type === 'candidate' && (!signal.candidate || !signal.candidate.candidate)) throw new Error('Invalid ICE candidate.');
  if ((signal.type === 'offer' || signal.type === 'answer') && (!signal.description || !signal.description.sdp)) throw new Error('Invalid session description.');
  const payload = JSON.stringify(signal);
  if (payload.length > APP.MAX_SIGNAL_BYTES) throw new Error('Signalling payload is too large.');
  const lock = LockService.getScriptLock();
  lock.waitLock(10000);
  try {
    const activeSession = authorizeSession_(request.sessionId, request.sessionToken);
    const sheet = sheet_('Signals');
    const all = sheet.getDataRange().getValues();
    let pending = 0;
    for (let i = 1; i < all.length; i++) {
      if (String(all[i][1]) === String(activeSession.values[0]) && new Date(all[i][6]).getTime() > Date.now()) pending++;
    }
    if (pending >= 200) throw new Error('Signalling queue is busy. Wait and retry.');
    const id = Utilities.getUuid();
    const now = new Date();
    const expiry = new Date(now.getTime() + APP.SIGNAL_TTL_SECONDS * 1000);
    sheet.appendRow([id, activeSession.values[0], sender, recipient, payload, now, expiry]);
    return {ok:true, signalId:id, expiresAt:expiry.toISOString()};
  } finally {
    lock.releaseLock();
  }
}

function pollSignals_(request) {
  const session = authorizeSession_(request.sessionId, request.sessionToken);
  const recipient = tokenRole_(session.values, request.sessionToken);
  const lock = LockService.getScriptLock();
  lock.waitLock(10000);
  try {
    const activeSession = authorizeSession_(request.sessionId, request.sessionToken);
    const activeRecipient = tokenRole_(activeSession.values, request.sessionToken);
    const sheet = sheet_('Signals');
    const values = sheet.getDataRange().getValues();
    const now = Date.now();
    const found = [];
    const deleteRows = [];
    const consumeRows = [];
    for (let i = 1; i < values.length; i++) {
      const row = values[i];
      if (String(row[1]) !== String(activeSession.values[0])) continue;
      const expiry = new Date(row[6]).getTime();
      if (!expiry || expiry < now) { deleteRows.push(i + 1); continue; }
      if (String(row[3]) === activeRecipient && found.length < 50) {
        let payload;
        try { payload = JSON.parse(String(row[4])); } catch (e) { payload = null; }
        if (payload) {
          found.push({signalId:String(row[0]), sender:String(row[2]), payload:payload});
          consumeRows.push(i + 1);
        } else deleteRows.push(i + 1);
      }
    }
    const rowsToDelete = deleteRows.concat(consumeRows);
    rowsToDelete.sort(function(a,b){return b-a;}).forEach(function(row){sheet.deleteRow(row);});
    return {ok:true, messages:found, serverTime:new Date().toISOString()};
  } finally {
    lock.releaseLock();
  }
}

function tokenRole_(row, token) {
  const digest = hash_(String(token));
  if (digest === row[2]) return 'HOST';
  if (digest === row[3]) return 'GUEST';
  throw new Error('Invalid session credentials.');
}


/**
 * Set Script Properties VRA_TURN_URLS, VRA_TURN_USERNAME and
 * VRA_TURN_CREDENTIAL to enable TURN. Without these, only public STUN is used.
 * TURN credentials are returned only after a valid session participant token
 * has been established.
 */
function iceServers_(sessionId) {
  const props = PropertiesService.getScriptProperties();
  const servers = [{urls:['stun:stun.l.google.com:19302']}];
  const urls = String(props.getProperty('VRA_TURN_URLS') || '').split(',').map(function(x){return x.trim();}).filter(Boolean);
  const sharedSecret = String(props.getProperty('VRA_TURN_SHARED_SECRET') || '');
  if (urls.length && sharedSecret) {
    const configuredTtl = Number(props.getProperty('VRA_TURN_CREDENTIAL_TTL_SECONDS') || 900);
    const ttl = isFinite(configuredTtl) ? Math.max(300, Math.min(3600, configuredTtl)) : 900;
    const expiry = Math.floor(Date.now() / 1000) + ttl;
    const username = expiry + ':' + String(sessionId).slice(0, 12);
    const digest = Utilities.computeHmacSha1Signature(username, sharedSecret, Utilities.Charset.UTF_8);
    const credential = Utilities.base64Encode(digest);
    servers.push({urls:urls, username:username, credential:credential});
  } else {
    // Optional compatibility for TURN providers that issue their own short-lived credentials.
    const username = String(props.getProperty('VRA_TURN_USERNAME') || '');
    const credential = String(props.getProperty('VRA_TURN_CREDENTIAL') || '');
    if (urls.length && username && credential) servers.push({urls:urls, username:username, credential:credential});
  }
  return servers;
}

function getSessionStatus_(code) {
  if (!/^[A-HJ-NP-Z2-9]{6}$/.test(code)) return {ok:false, error:'Invalid session code.'};
  const found = findSessionByCode_(code);
  if (!found) return {ok:false, error:'Session not found.'};
  const row = found.values;
  if (row[4] !== 'ENDED' && new Date(row[6]).getTime() < Date.now()) {
    updateSessionCell_(found.row, 5, 'EXPIRED');
    return {ok:true, status:'EXPIRED'};
  }
  return {ok:true, status:row[4], expiresAt:new Date(row[6]).toISOString()};
}

function authorizeSession_(sessionId, token, allowEnded) {
  if (!sessionId || !token) throw new Error('Session credentials are required.');
  const sheet = sheet_('Sessions');
  const values = sheet.getDataRange().getValues();
  const digest = hash_(String(token));
  for (let i = 1; i < values.length; i++) {
    const row = values[i];
    if (String(row[0]) === String(sessionId)) {
      if (row[4] === 'ENDED' && allowEnded) {
        if (digest !== row[2] && digest !== row[3]) throw new Error('Invalid session credentials.');
        return {row:i + 1, values:row};
      }
      if (row[4] === 'ENDED' || row[4] === 'EXPIRED') throw new Error('Session is no longer active.');
      if (new Date(row[6]).getTime() < Date.now()) {
        updateSessionCell_(i + 1, 5, 'EXPIRED');
        throw new Error('Session has expired.');
      }
      if (digest !== row[2] && digest !== row[3]) throw new Error('Invalid session credentials.');
      return {row:i + 1, values:row};
    }
  }
  throw new Error('Session not found.');
}

function findSessionByCode_(code) {
  const values = sheet_('Sessions').getDataRange().getValues();
  for (let i = values.length - 1; i >= 1; i--) {
    if (String(values[i][1]) === code) return {row:i + 1, values:values[i]};
  }
  return null;
}

function updateSessionCell_(row, column, value) {
  sheet_('Sessions').getRange(row, column).setValue(value);
}

function activity_(sessionId, event, actor) {
  sheet_('Activity').appendRow([new Date(), sessionId, event, actor]);
}

function sheet_(name) {
  const id = PropertiesService.getScriptProperties().getProperty(APP.PROP_SHEET_ID);
  if (!id) throw new Error('Run setupVeehiceeRemoteAssist() first.');
  const sheet = SpreadsheetApp.openById(id).getSheetByName(name);
  if (!sheet) throw new Error('Missing data sheet: ' + name);
  return sheet;
}

function randomCode_() {
  const chars = 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789';
  // Apps Script has no Web Crypto getRandomValues API; UUID entropy is generated server-side.
  const entropy = Utilities.getUuid().replace(/-/g, '');
  // Map 30 bits from UUID entropy into six 5-bit symbols (32 choices each).
  const value = parseInt(entropy.slice(0, 8), 16) >>> 0;
  let code = '';
  for (let i = 0; i < 6; i++) {
    const index = (value >>> (27 - (i * 5))) & 31;
    code += chars.charAt(index);
  }
  return code;
}

function randomToken_() {
  return Utilities.getUuid().replace(/-/g, '') + Utilities.getUuid().replace(/-/g, '');
}

function hash_(value) {
  const bytes = Utilities.computeDigest(Utilities.DigestAlgorithm.SHA_256, value, Utilities.Charset.UTF_8);
  return bytes.map(function(b) { const v = (b + 256) % 256; return ('0' + v.toString(16)).slice(-2); }).join('');
}

function cleanLabel_(value) {
  return String(value || '').replace(/[<>\r\n]/g, '').trim().slice(0, 60);
}

function output_(object) {
  return ContentService.createTextOutput(JSON.stringify(object)).setMimeType(ContentService.MimeType.JSON);
}
