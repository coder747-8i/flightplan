// What a tapped airspace means: its facts from the chart data, and the rules that go with its class.
// A plain-English summary of 14 CFR 91 and the AIM for planning; the regulations and the chart legend decide.

export const KIND_NAME: Record<string, string> = {
  B: 'Class B', C: 'Class C', D: 'Class D', E2: 'Class E surface', E3: 'Class E extension', E4: 'Class E extension',
  E5: 'Class E', E6: 'Class E (en route)', MODEC: 'Mode C veil', R: 'Restricted', P: 'Prohibited', W: 'Warning', A: 'Alert', MOA: 'MOA',
}

const VFR_B = 'VFR minimums: 3 SM visibility, clear of clouds.'
const VFR_CD = 'VFR minimums: 3 SM visibility, 500 ft below, 1,000 ft above and 2,000 ft horizontally from clouds.'
const VFR_E = 'VFR minimums: 3 SM, 500 ft below / 1,000 ft above / 2,000 ft horizontal from clouds below 10,000 ft MSL; 5 SM and 1,000 / 1,000 / 1 SM above 10,000 ft MSL.'
const ADSB = 'ADS-B Out is required (14 CFR 91.225).'

const RULES: Record<string, { summary: string; rules: string[] }> = {
  B: {
    summary: 'Busiest airports. Surface to about 10,000 ft in layers shaped like an upside-down wedding cake.',
    rules: [
      'You need an explicit ATC clearance ("cleared into the Bravo") before you enter.',
      'Two-way radio and a Mode C transponder are required.',
      ADSB,
      'Student pilots need a logbook endorsement to operate here.',
      VFR_B,
      'Speed limit 250 kt below 10,000 ft MSL.',
    ],
  },
  C: {
    summary: 'Airports with an operating control tower, radar approach control and a fair amount of traffic.',
    rules: [
      'Establish two-way radio contact with ATC before you enter, and keep it while inside. Being told to "standby" without your callsign does not count.',
      'A Mode C transponder is required inside and above the area, up to 10,000 ft MSL.',
      ADSB,
      VFR_CD,
      'Speed limit 200 kt at or below 2,500 ft AGL within 4 NM of the primary airport.',
    ],
  },
  D: {
    summary: 'Airports with an operating control tower. The tower is only part-time at some airports; the airspace then reverts to Class E or G when it is closed.',
    rules: [
      'Establish two-way radio contact with the tower before you enter, and keep it while inside.',
      VFR_CD,
      'Speed limit 200 kt at or below 2,500 ft AGL within 4 NM of the primary airport.',
      'A transponder is not required by the class itself. A Mode C veil or ADS-B rules can still apply.',
    ],
  },
  E: {
    summary: 'Controlled airspace that is not A, B, C or D.',
    rules: [
      'No ATC contact is required for VFR flight.',
      VFR_E,
      'Where it begins at the surface, Special VFR needs an ATC clearance when you are below those minimums.',
    ],
  },
  MODEC: {
    summary: 'The Mode C veil: a 30 NM ring around a Class B primary airport.',
    rules: [
      'A transponder with Mode C is required inside the ring, from the surface up to 10,000 ft MSL.',
      ADSB,
    ],
  },
  R: {
    summary: 'Restricted area: hazards such as artillery, aerial gunnery or missile firing.',
    rules: [
      'Do not enter while it is active unless you have permission from the using or controlling agency.',
      'Call the controlling agency or ATC, or check NOTAMs, for the current status.',
    ],
  },
  P: {
    summary: 'Prohibited area: flight is not allowed for security or national welfare reasons.',
    rules: ['Do not enter. There is no way to get permission for most of them.'],
  },
  MOA: {
    summary: 'Military operations area: separates military training from IFR traffic.',
    rules: [
      'VFR flight is allowed, but training can involve high-speed aircraft and abrupt maneuvers.',
      'Check with ATC or the controlling agency for activity before you cross it.',
      'Check NOTAMs for the times it is in use.',
    ],
  },
  W: {
    summary: 'Warning area: hazardous activity over international or coastal waters beginning 3 NM from the coast.',
    rules: ['Flight is not prohibited, but the activity can be hazardous.', 'Check NOTAMs and the controlling agency before you enter.'],
  },
  A: {
    summary: 'Alert area: a high volume of pilot training or unusual aerial activity.',
    rules: ['No special entry rules; be extra alert for other traffic.', 'All pilots are responsible for collision avoidance in an alert area.'],
  },
}

function ruleKey(kind: string): string {
  return kind.startsWith('E') ? 'E' : kind
}

export interface Rundown {
  title: string
  summary: string
  facts: [string, string][]
  rules: string[]
  remarks: string
}

function feet(n: number): string {
  return `${Math.round(n).toLocaleString('en-US')} ft`
}

/** Feature properties of an `airspace` tile feature -> what to show. */
export function rundown(pr: Record<string, any>): Rundown {
  const kind = String(pr.kind ?? '')
  const info = RULES[ruleKey(kind)]
  const facts: [string, string][] = []
  facts.push(['Type', KIND_NAME[kind] ?? kind])
  if (pr.name) facts.push(['Name', pr.name])
  const lo = Number(pr.lo ?? 0), hi = Number(pr.hi ?? 0)
  const loText = lo === 0 ? 'Surface' : `${feet(lo)} ${pr.lo_agl ? 'AGL' : 'MSL'}`
  const hiText = hi >= 99999 ? 'Unlimited' : `${feet(hi >= 0 && hi % 100 === 99 ? hi + 1 : hi)} MSL`
  facts.push(['Floor', loText])
  facts.push(['Ceiling', hiText])
  if (pr.ident) facts.push(['Airport', pr.ident])
  if (pr.times) facts.push(['Times of use', pr.times])
  if (pr.hours) facts.push(['Hours', pr.hours === 'C' ? 'Continuous' : pr.hours])
  if (pr.agency) facts.push(['Controlling agency', pr.agency])
  return {
    title: pr.name || KIND_NAME[kind] || 'Airspace',
    summary: info?.summary ?? '',
    facts,
    rules: info?.rules ?? [],
    remarks: String(pr.remarks ?? '').trim(),
  }
}
