use super::source::{self, Evidence, ReadError};
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use std::{
    collections::BTreeMap,
    fs::{self, File, OpenOptions},
    io::Write,
    path::{Path, PathBuf},
    time::{SystemTime, UNIX_EPOCH},
};
use uuid::Uuid;

const QUICK_DELAY: u64 = 30;
const DAY: u64 = 86_400;
const MAX_TASKS: usize = 40;
const MAX_SOURCES: usize = 5;
const RUN_HISTORY: usize = 14;
const ACTIVITY_HISTORY: usize = 100;
const MAX_ATTEMPTS: u8 = 3;
const LEASE: u64 = 30;
const SCHEMA: u32 = 1;
const STORAGE_ERROR: &str = "Spark could not save its task data.";
const STALE: &str = "This task changed. Review its current state and try again.";
type Result<T> = std::result::Result<T, &'static str>;

pub(super) fn now() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .unwrap_or_default()
        .as_secs()
}

#[derive(Clone, Copy, Debug, Deserialize, PartialEq, Serialize)]
#[serde(rename_all = "snake_case")]
enum Status {
    Queued,
    Running,
    Scheduled,
    Paused,
    Completed,
    Failed,
    Cancelled,
    Expired,
}

impl Status {
    fn terminal(self) -> bool {
        matches!(
            self,
            Self::Completed | Self::Failed | Self::Cancelled | Self::Expired
        )
    }
}

#[derive(Clone, Copy, Deserialize)]
#[serde(rename_all = "snake_case")]
pub(crate) enum Action {
    Pause,
    Resume,
    Cancel,
    RunNow,
    Delete,
}

#[derive(Deserialize)]
#[serde(tag = "kind", rename_all = "snake_case", deny_unknown_fields)]
pub(crate) enum Request {
    List,
    Create {
        id: String,
        goal: String,
        urls: Vec<String>,
        daily: bool,
        #[serde(default)]
        quick: bool,
        days: u64,
    },
    EditGoal {
        id: String,
        version: u64,
        goal: String,
    },
    Change {
        id: String,
        version: u64,
        action: Action,
    },
}

#[derive(Clone, Deserialize, Serialize)]
pub(crate) struct Task {
    id: String,
    owner: String,
    goal: String,
    daily: bool,
    #[serde(default)]
    quick: bool,
    days: u64,
    expires_at: u64,
    due_at: u64,
    version: u64,
    status: Status,
    sources: Vec<Source>,
    runs: Vec<Run>,
    activity: Vec<Activity>,
}

#[derive(Clone, Deserialize, Serialize)]
struct Source {
    url: String,
    digest: Option<[u8; 32]>,
}

#[derive(Clone, Deserialize, Serialize)]
struct Run {
    id: String,
    task_version: u64,
    goal: String,
    started_at: u64,
    status: Status,
    steps: Vec<Step>,
}

#[derive(Clone, Deserialize, Serialize)]
struct Step {
    id: String,
    attempts: u8,
    due_at: u64,
    lease_until: Option<u64>,
    outcome: Option<Outcome>,
}

#[derive(Clone, Deserialize, Serialize)]
struct Outcome {
    at: u64,
    status: OutcomeStatus,
    bytes: Option<usize>,
    error: Option<String>,
}

#[derive(Clone, Copy, Debug, Deserialize, PartialEq, Serialize)]
#[serde(rename_all = "snake_case")]
enum OutcomeStatus {
    Baseline,
    Changed,
    Unchanged,
    Failed,
}

#[derive(Clone, Deserialize, Serialize)]
struct Activity {
    id: String,
    at: u64,
    actor: String,
    run_id: Option<String>,
    step_id: Option<String>,
    message: String,
}

#[derive(Clone, Deserialize, Serialize)]
struct Snapshot {
    schema: u32,
    tasks: Vec<Task>,
    #[serde(default)]
    requests: BTreeMap<String, RequestHistory>,
}

// Kept in the on-disk snapshot so Task's IPC representation stays the same.
#[derive(Clone, Deserialize, Serialize)]
struct RequestHistory {
    initial_goal_digest: Option<[u8; 32]>,
    last_resume_version: Option<u64>,
}

pub(super) struct Store {
    directory: PathBuf,
    current: Snapshot,
    instance: Uuid,
    // Task ID to owner for writes the scheduler could not durably save.
    scheduler_blocked_tasks: BTreeMap<String, String>,
    // Hold the exclusive lock across reads, writes and recovery for this installation.
    _lock: File,
}

pub(super) struct Job {
    instance: Uuid,
    task: String,
    run: String,
    step: usize,
    attempt: u8,
    pub url: String,
}

impl Store {
    pub fn open(directory: &Path) -> Result<Self> {
        fs::create_dir_all(directory).map_err(|_| STORAGE_ERROR)?;
        let lock = private_file(&directory.join("tasks.lock"), false)?;
        lock.try_lock()
            .map_err(|_| "Spark is already open in another Omnix process.")?;
        let mut current = match fs::read(directory.join("tasks.json")) {
            Ok(bytes) => serde_json::from_slice::<Snapshot>(&bytes)
                .map_err(|_| "Spark task data could not be read.")?,
            Err(error) if error.kind() == std::io::ErrorKind::NotFound => Snapshot {
                schema: SCHEMA,
                tasks: Vec::new(),
                requests: BTreeMap::new(),
            },
            Err(_) => return Err("Spark task data could not be read."),
        };
        if current.schema != SCHEMA {
            return Err("This version of Omnix cannot open the Spark task data.");
        }
        for task in &current.tasks {
            current.requests.entry(task.id.clone()).or_insert_with(|| {
                // Pilot snapshots have the original goal if the initial run is still retained.
                let initial_goal_digest = task
                    .runs
                    .first()
                    .filter(|run| run.task_version == 1)
                    .map(|run| Sha256::digest(run.goal.as_bytes()).into());
                RequestHistory {
                    initial_goal_digest,
                    last_resume_version: None,
                }
            });
        }
        match fs::remove_file(directory.join("tasks.next")) {
            Ok(()) => (),
            Err(error) if error.kind() == std::io::ErrorKind::NotFound => (),
            Err(_) => return Err(STORAGE_ERROR),
        }
        Ok(Self {
            directory: directory.to_path_buf(),
            current,
            instance: Uuid::new_v4(),
            scheduler_blocked_tasks: BTreeMap::new(),
            _lock: lock,
        })
    }

    // After rename, the snapshot is visible even if the directory sync fails.
    fn commit(&mut self, next: Snapshot) -> Result<bool> {
        let bytes = serde_json::to_vec(&next).map_err(|_| STORAGE_ERROR)?;
        let staging = self.directory.join("tasks.next");
        let mut file = private_file(&staging, true)?;
        file.write_all(&bytes)
            .and_then(|_| file.sync_all())
            .map_err(|_| STORAGE_ERROR)?;
        drop(file);
        fs::rename(staging, self.directory.join("tasks.json")).map_err(|_| STORAGE_ERROR)?;
        self.current = next;
        #[cfg(unix)]
        if File::open(&self.directory)
            .and_then(|directory| directory.sync_all())
            .is_err()
        {
            eprintln!("Spark could not sync its storage directory.");
            return Ok(false);
        }
        self.scheduler_blocked_tasks.retain(|id, owner| {
            self.current
                .tasks
                .iter()
                .any(|task| task.id == *id && task.owner == *owner && !task.status.terminal())
        });
        Ok(true)
    }

    fn commit_scheduler(
        &mut self,
        next: Snapshot,
        affected_tasks: impl IntoIterator<Item = (String, String)>,
    ) -> Result<()> {
        match self.commit(next) {
            Ok(true) => {
                for (id, _) in affected_tasks {
                    self.scheduler_blocked_tasks.remove(&id);
                }
                Ok(())
            }
            Ok(false) | Err(_) => {
                self.scheduler_blocked_tasks.extend(affected_tasks);
                Err(STORAGE_ERROR)
            }
        }
    }

    pub(super) fn scheduler_storage_blocked(&self, owner: &str) -> bool {
        self.scheduler_blocked_tasks
            .values()
            .any(|blocked_owner| blocked_owner == owner)
    }

    pub fn request(&mut self, owner: &str, request: Request, time: u64) -> Result<Vec<Task>> {
        if self
            .current
            .tasks
            .iter()
            .any(|task| task.owner == owner && task.has_expired(time))
        {
            let mut next = self.current.clone();
            for task in next.tasks.iter_mut().filter(|task| task.owner == owner) {
                task.expire(time);
            }
            self.commit(next)?;
        }
        if matches!(request, Request::List) {
            return Ok(self.tasks(owner));
        }
        let mut next = self.current.clone();
        match request {
            Request::List => unreachable!(),
            Request::Create {
                id,
                goal,
                urls,
                daily,
                quick,
                days,
            } => {
                let id = Uuid::parse_str(&id)
                    .map_err(|_| "Invalid Spark request identifier.")?
                    .to_string();
                let goal = goal_text(goal)?;
                let goal_digest = Sha256::digest(goal.as_bytes()).into();
                let sources = sources(urls)?;
                if !matches!(days, 1 | 7 | 30) || (daily && (days == 1 || quick)) {
                    return Err("Choose a supported task duration.");
                }
                if let Some(saved) = next
                    .tasks
                    .iter()
                    .find(|task| task.id == id && task.owner == owner)
                {
                    if next.requests[&id].initial_goal_digest == Some(goal_digest)
                        && saved.daily == daily
                        && saved.quick == quick
                        && saved.days == days
                        && saved
                            .sources
                            .iter()
                            .map(|source| &source.url)
                            .eq(sources.iter().map(|source| &source.url))
                    {
                        return Ok(self.tasks(owner));
                    }
                    return Err("This Spark request identifier is already in use.");
                }
                // IDs are also used by the scheduler and must be unique across accounts.
                if next.tasks.iter().any(|task| task.id == id) {
                    return Err("This Spark request identifier is already in use.");
                }
                if next.tasks.len() >= MAX_TASKS {
                    return Err("This installation has reached its Spark task limit.");
                }
                next.requests.insert(
                    id.clone(),
                    RequestHistory {
                        initial_goal_digest: Some(goal_digest),
                        last_resume_version: None,
                    },
                );
                let mut task = Task {
                    id,
                    owner: owner.into(),
                    goal,
                    sources,
                    daily,
                    quick,
                    days,
                    expires_at: time + days * DAY,
                    due_at: time,
                    version: 0,
                    status: Status::Queued,
                    runs: Vec::new(),
                    activity: Vec::new(),
                };
                task.record(time, "user", None, "Created task");
                task.enqueue(time, "user");
                next.tasks.push(task);
            }
            Request::EditGoal { id, version, goal } => {
                let index = task_index(&next.tasks, owner, &id, Some(version))?;
                let task = &mut next.tasks[index];
                task.goal = goal_text(goal)?;
                task.record(time, "user", None, "Updated task goal");
            }
            Request::Change {
                id,
                version,
                action,
            } => {
                // Progress may change the version while the user is stopping a task.
                let checked_version =
                    (!matches!(action, Action::Pause | Action::Cancel)).then_some(version);
                let index = task_index(&next.tasks, owner, &id, checked_version)?;
                let task = &mut next.tasks[index];
                if version > task.version {
                    return Err(STALE);
                }
                if matches!(action, Action::Delete) {
                    if !task.status.terminal() {
                        return Err("Cancel this task before deleting its history.");
                    }
                    next.tasks.remove(index);
                    next.requests.remove(&id);
                } else {
                    let history = next
                        .requests
                        .get_mut(&id)
                        .expect("saved task request history");
                    let already_stopped = match action {
                        Action::Pause => {
                            task.status == Status::Paused
                                || history
                                    .last_resume_version
                                    .is_some_and(|last| version < last)
                        }
                        Action::Cancel => task.status == Status::Cancelled,
                        _ => false,
                    };
                    let cancel_blocked_task = matches!(action, Action::Cancel)
                        && self
                            .scheduler_blocked_tasks
                            .get(&id)
                            .is_some_and(|blocked_owner| blocked_owner == owner);
                    if already_stopped && !cancel_blocked_task {
                        return Ok(self.tasks(owner));
                    }
                    // A prior cancellation can be visible even if its directory sync failed.
                    if !already_stopped {
                        task.change(action, time)?;
                    }
                    if matches!(action, Action::Resume) {
                        history.last_resume_version = Some(task.version);
                    }
                }
            }
        }
        self.commit(next)?;
        Ok(self.tasks(owner))
    }

    fn tasks(&self, owner: &str) -> Vec<Task> {
        self.current
            .tasks
            .iter()
            .rev()
            .filter(|task| task.owner == owner)
            .cloned()
            .collect()
    }

    pub fn source_url(&self, owner: &str, id: &str, index: usize) -> Result<&str> {
        self.current
            .tasks
            .iter()
            .find(|task| task.owner == owner && task.id == id)
            .and_then(|task| task.sources.get(index))
            .map(|source| source.url.as_str())
            .ok_or("Spark source unavailable.")
    }

    pub fn claim(&mut self, time: u64) -> Result<Option<Job>> {
        if !self.current.tasks.iter().any(|task| task.ready(time)) {
            return Ok(None);
        }
        let mut next = self.current.clone();
        let mut job = None;
        let mut affected_tasks = Vec::new();
        for task in &mut next.tasks {
            if !task.expire(time) {
                if job.is_some() || !task.ready(time) {
                    continue;
                }
                if task.status == Status::Scheduled {
                    task.enqueue(time, "worker");
                }
                job = task.claim(time, self.instance);
            }
            affected_tasks.push((task.id.clone(), task.owner.clone()));
        }
        self.commit_scheduler(next, affected_tasks)?;
        Ok(job)
    }

    pub fn active(&self, job: &Job, time: u64) -> bool {
        self.active_task(job, time).is_some()
    }

    pub fn finish(
        &mut self,
        job: &Job,
        result: std::result::Result<Evidence, ReadError>,
        time: u64,
    ) -> Result<()> {
        let Some(index) = self.active_task(job, time) else {
            return Ok(());
        };
        let mut next = self.current.clone();
        let task = &mut next.tasks[index];
        task.finish(job.step, result, time);
        let affected_task = (task.id.clone(), task.owner.clone());
        self.commit_scheduler(next, [affected_task])
    }

    fn active_task(&self, job: &Job, time: u64) -> Option<usize> {
        if job.instance != self.instance {
            return None;
        }
        self.current
            .tasks
            .iter()
            .position(|task| task.active(job, time))
    }
}

fn private_file(path: &Path, truncate: bool) -> Result<File> {
    let mut options = OpenOptions::new();
    options
        .read(true)
        .write(true)
        .create(true)
        .truncate(truncate);
    #[cfg(unix)]
    {
        use std::os::unix::fs::OpenOptionsExt;
        options.mode(0o600);
    }
    options.open(path).map_err(|_| STORAGE_ERROR)
}

fn goal_text(goal: String) -> Result<String> {
    let goal = goal.trim();
    if goal.is_empty() || goal.chars().count() > 240 || goal.chars().any(char::is_control) {
        return Err("Enter a goal of 1 to 240 characters on a single line.");
    }
    Ok(goal.into())
}

fn sources(urls: Vec<String>) -> Result<Vec<Source>> {
    if urls.is_empty() || urls.len() > MAX_SOURCES {
        return Err("Enter one to five public HTTPS sources.");
    }
    let mut sources: Vec<Source> = Vec::new();
    for raw in urls {
        let url = source::validate(&raw)?.to_string();
        if sources.iter().any(|source| source.url == url) {
            return Err("Enter each source only once.");
        }
        sources.push(Source { url, digest: None });
    }
    Ok(sources)
}

fn task_index(tasks: &[Task], owner: &str, id: &str, version: Option<u64>) -> Result<usize> {
    let index = tasks
        .iter()
        .position(|task| task.owner == owner && task.id == id)
        .ok_or("Spark task unavailable.")?;
    if version.is_some_and(|version| tasks[index].version != version) {
        return Err(STALE);
    }
    Ok(index)
}

impl Task {
    fn record(&mut self, time: u64, actor: &str, step: Option<usize>, message: &str) {
        self.version += 1;
        let run = self.runs.last();
        self.activity.push(Activity {
            id: Uuid::new_v4().to_string(),
            at: time,
            actor: actor.into(),
            run_id: run.map(|run| run.id.clone()),
            step_id: step.map(|index| run.expect("activity run").steps[index].id.clone()),
            message: message.into(),
        });
        if self.activity.len() > ACTIVITY_HISTORY {
            self.activity.remove(0);
        }
    }

    fn enqueue(&mut self, time: u64, actor: &str) {
        self.status = Status::Queued;
        self.runs.push(Run {
            id: Uuid::new_v4().to_string(),
            task_version: self.version,
            goal: self.goal.clone(),
            started_at: time,
            status: Status::Queued,
            steps: self
                .sources
                .iter()
                .map(|_| Step {
                    id: Uuid::new_v4().to_string(),
                    attempts: 0,
                    due_at: time,
                    lease_until: None,
                    outcome: None,
                })
                .collect(),
        });
        if self.runs.len() > RUN_HISTORY {
            self.runs.remove(0);
        }
        self.record(time, actor, None, "Queued run");
    }

    fn stop(&mut self, status: Status, time: u64, actor: &str, message: &str) {
        self.status = status;
        if let Some(run) = self.runs.last_mut().filter(|run| !run.status.terminal()) {
            run.status = status;
            for step in &mut run.steps {
                step.lease_until = None;
            }
        }
        self.record(time, actor, None, message);
    }

    fn change(&mut self, action: Action, time: u64) -> Result<()> {
        match action {
            Action::Pause
                if matches!(
                    self.status,
                    Status::Queued | Status::Running | Status::Scheduled
                ) && time < self.expires_at =>
            {
                self.stop(Status::Paused, time, "user", "Paused task");
            }
            Action::Resume if self.status == Status::Paused && time < self.expires_at => {
                let run = self.runs.last_mut().expect("paused task has a run");
                if run.status == Status::Paused {
                    run.status = Status::Queued;
                    self.status = Status::Queued;
                } else {
                    self.status = Status::Scheduled;
                }
                self.record(time, "user", None, "Resumed task");
            }
            Action::Cancel if !self.status.terminal() => {
                self.stop(Status::Cancelled, time, "user", "Cancelled task");
            }
            Action::RunNow
                if matches!(
                    self.status,
                    Status::Completed | Status::Failed | Status::Scheduled
                ) && time < self.expires_at =>
            {
                self.enqueue(time, "user");
            }
            _ => return Err("This action is unavailable in the current task state."),
        }
        Ok(())
    }

    fn has_expired(&self, time: u64) -> bool {
        time >= self.expires_at && !self.status.terminal()
    }

    fn expire(&mut self, time: u64) -> bool {
        if !self.has_expired(time) {
            return false;
        }
        self.stop(Status::Expired, time, "worker", "Task expired");
        true
    }

    fn ready(&self, time: u64) -> bool {
        if self.has_expired(time) {
            return true;
        }
        match self.status {
            Status::Scheduled => time >= self.due_at,
            Status::Queued | Status::Running => self.runs.last().is_some_and(|run| {
                !run.steps
                    .iter()
                    .any(|step| step.lease_until.is_some_and(|lease| time < lease))
                    && run.steps.iter().any(|step| step.ready(time))
            }),
            _ => false,
        }
    }

    fn claim(&mut self, time: u64, instance: Uuid) -> Option<Job> {
        for step in &mut self.runs.last_mut()?.steps {
            if step.lease_until.is_some_and(|lease| lease <= time) {
                step.lease_until = None;
            }
        }
        loop {
            let run = self.runs.last_mut()?;
            let index = run.steps.iter().position(|step| step.ready(time))?;
            let step = &mut run.steps[index];
            if step.attempts >= MAX_ATTEMPTS {
                self.finish(index, Err(ReadError::Temporary), time);
                continue;
            }
            step.attempts += 1;
            step.lease_until = Some(time + LEASE);
            let job = Job {
                instance,
                task: self.id.clone(),
                run: run.id.clone(),
                step: index,
                attempt: step.attempts,
                url: self.sources[index].url.clone(),
            };
            self.status = Status::Running;
            run.status = Status::Running;
            self.record(time, "worker", Some(index), "Authorized scoped HTTPS read");
            return Some(job);
        }
    }

    fn active(&self, job: &Job, time: u64) -> bool {
        self.id == job.task
            && self.status == Status::Running
            && time < self.expires_at
            && self
                .runs
                .last()
                .filter(|run| run.id == job.run && run.status == Status::Running)
                .and_then(|run| run.steps.get(job.step))
                .is_some_and(|step| {
                    step.outcome.is_none()
                        && step.attempts == job.attempt
                        && step.lease_until.is_some_and(|end| time < end)
                })
    }

    fn finish(
        &mut self,
        index: usize,
        result: std::result::Result<Evidence, ReadError>,
        time: u64,
    ) {
        let run = self.runs.last_mut().expect("attempt has a run");
        let step = &mut run.steps[index];
        step.lease_until = None;
        let message = match result {
            Ok(evidence) => {
                let previous = self.sources[index].digest.replace(evidence.digest);
                let (status, message) = match previous {
                    Some(previous) if previous == evidence.digest => {
                        (OutcomeStatus::Unchanged, "Source unchanged")
                    }
                    Some(_) => (OutcomeStatus::Changed, "Source changed"),
                    None => (OutcomeStatus::Baseline, "Saved source baseline"),
                };
                step.outcome = Some(Outcome {
                    at: time,
                    status,
                    bytes: Some(evidence.bytes),
                    error: None,
                });
                message
            }
            Err(ReadError::Temporary) if step.attempts < MAX_ATTEMPTS => {
                step.due_at = time + 5 * u64::from(step.attempts);
                "Source temporarily unavailable. Retry scheduled."
            }
            Err(error) => {
                step.outcome = Some(Outcome {
                    at: time,
                    status: OutcomeStatus::Failed,
                    bytes: None,
                    error: Some(error.message().into()),
                });
                error.message()
            }
        };
        let final_message = if run.steps.iter().all(|step| step.outcome.is_some()) {
            let failed = run.steps.iter().any(|step| {
                step.outcome
                    .as_ref()
                    .is_some_and(|outcome| outcome.status == OutcomeStatus::Failed)
            });
            run.status = if failed {
                Status::Failed
            } else {
                Status::Completed
            };
            // Only the initial successful run may schedule a quick comparison.
            // Manual runs, retries and a resumed comparison never start a loop.
            let completed = run.status;
            let repeat = self.quick && self.runs.len() == 1;
            self.due_at = time + if repeat { QUICK_DELAY } else { DAY };
            self.status = if (self.daily || repeat) && !failed && self.due_at < self.expires_at {
                Status::Scheduled
            } else {
                completed
            };
            Some(if failed {
                "Run finished with failed sources"
            } else {
                "Completed run"
            })
        } else {
            run.status = Status::Queued;
            self.status = Status::Queued;
            None
        };
        self.record(time, "worker", Some(index), message);
        if let Some(message) = final_message {
            self.record(time, "worker", None, message);
        }
    }
}

impl Step {
    fn ready(&self, time: u64) -> bool {
        self.outcome.is_none()
            && self.due_at <= time
            && self.lease_until.is_none_or(|lease| lease <= time)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    const OWNER: &str = "account-a";
    const OTHER: &str = "account-b";
    const START: u64 = 1_000;
    const URLS: [&str; 2] = ["https://example.org/news", "https://example.org/feed"];

    struct Directory(PathBuf);

    impl Directory {
        fn new() -> Self {
            Self(std::env::temp_dir().join(format!("omnix-spark-test-{}", Uuid::new_v4())))
        }

        fn open(&self) -> Store {
            Store::open(&self.0).unwrap()
        }
    }

    impl Drop for Directory {
        fn drop(&mut self) {
            let _ = fs::remove_dir_all(&self.0);
        }
    }

    fn creation(id: &str, daily: bool, urls: &[&str]) -> Request {
        Request::Create {
            id: id.into(),
            goal: "Watch releases".into(),
            urls: urls.iter().map(|url| (*url).into()).collect(),
            daily,
            quick: false,
            days: 7,
        }
    }

    fn create(store: &mut Store, daily: bool, urls: &[&str]) -> Task {
        store
            .request(
                OWNER,
                creation(&Uuid::new_v4().to_string(), daily, urls),
                START,
            )
            .unwrap()
            .remove(0)
    }

    fn change(store: &mut Store, task: &Task, action: Action, time: u64) -> Result<Vec<Task>> {
        store.request(
            OWNER,
            Request::Change {
                id: task.id.clone(),
                version: task.version,
                action,
            },
            time,
        )
    }

    fn evidence(digest: u8) -> std::result::Result<Evidence, ReadError> {
        Ok(Evidence {
            digest: [digest; 32],
            bytes: 74,
        })
    }

    #[test]
    fn quick_comparison_survives_restart_and_pause_then_stops() {
        let dir = Directory::new();
        let mut store = dir.open();
        let id = Uuid::new_v4().to_string();
        let quick = || Request::Create {
            id: id.clone(),
            goal: "Watch releases".into(),
            urls: vec![URLS[0].into()],
            daily: false,
            quick: true,
            days: 7,
        };
        store.request(OWNER, quick(), START).unwrap();
        let job = store.claim(START).unwrap().unwrap();
        store.finish(&job, evidence(1), START + 2).unwrap();
        let task = store.request(OWNER, quick(), START + 3).unwrap().remove(0);
        assert_eq!(task.status, Status::Scheduled);
        assert_eq!(task.due_at, START + 32);
        assert!(
            store
                .request(OWNER, creation(&id, false, &URLS[..1]), START + 3)
                .is_err()
        );
        drop(store);
        let mut store = dir.open();
        assert!(store.claim(START + 31).unwrap().is_none());
        let paused = change(&mut store, &task, Action::Pause, START + 31)
            .unwrap()
            .remove(0);
        assert!(store.claim(START + 35).unwrap().is_none());
        change(&mut store, &paused, Action::Resume, START + 36).unwrap();
        let job = store.claim(START + 36).unwrap().unwrap();
        store.finish(&job, evidence(2), START + 37).unwrap();
        let task = store.tasks(OWNER).remove(0);
        assert_eq!(task.runs.len(), 2);
        assert_eq!(task.status, Status::Completed);
        assert_eq!(
            task.runs[1].steps[0].outcome.as_ref().unwrap().status,
            OutcomeStatus::Changed
        );
        change(&mut store, &task, Action::RunNow, START + 40).unwrap();
        let job = store.claim(START + 40).unwrap().unwrap();
        store.finish(&job, evidence(2), START + 41).unwrap();
        assert!(store.claim(START + DAY * 2).unwrap().is_none());
        assert_eq!(store.tasks(OWNER)[0].runs.len(), 3);
    }

    #[test]
    fn quick_checks_respect_cancellation_and_failed_baselines() {
        for failed in [true, false] {
            let dir = Directory::new();
            let mut store = dir.open();
            let mut create = creation(&Uuid::new_v4().to_string(), false, &URLS);
            if let Request::Create { quick, .. } = &mut create {
                *quick = true;
            }
            store.request(OWNER, create, START).unwrap();
            let job = store.claim(START).unwrap().unwrap();
            store.finish(&job, evidence(1), START + 1).unwrap();
            let job = store.claim(START + 2).unwrap().unwrap();
            store
                .finish(
                    &job,
                    if failed {
                        Err(ReadError::Redirect)
                    } else {
                        evidence(2)
                    },
                    START + 3,
                )
                .unwrap();
            let task = store.tasks(OWNER).remove(0);
            if failed {
                assert_eq!(task.status, Status::Failed);
            } else {
                change(&mut store, &task, Action::Cancel, START + 4).unwrap();
            }
            assert!(store.claim(START + 60).unwrap().is_none());
            assert_eq!(store.tasks(OWNER)[0].runs.len(), 1);
        }
    }

    #[test]
    fn creation_is_idempotent_and_task_access_uses_the_authenticated_owner() {
        let directory = Directory::new();
        let mut store = directory.open();
        let task = create(&mut store, false, &URLS);
        let duplicate = store
            .request(OWNER, creation(&task.id, false, &URLS), START)
            .unwrap();
        assert_eq!(duplicate.len(), 1);
        assert_eq!(duplicate[0].runs[0].id, task.runs[0].id);
        assert!(
            store
                .request(OWNER, creation(&task.id, true, &URLS), START)
                .is_err()
        );
        assert!(
            store
                .request(OTHER, Request::List, START)
                .unwrap()
                .is_empty()
        );
        assert!(
            store
                .request(OTHER, creation(&task.id, false, &URLS), START)
                .is_err()
        );
        assert!(store.source_url(OTHER, &task.id, 0).is_err());
        assert!(
            store
                .request(
                    OTHER,
                    Request::Change {
                        id: task.id.clone(),
                        version: task.version,
                        action: Action::Cancel,
                    },
                    START
                )
                .is_err()
        );
        assert_eq!(store.source_url(OWNER, &task.id, 0).unwrap(), URLS[0]);
        assert!(
            store
                .request(
                    OWNER,
                    creation(&Uuid::new_v4().to_string(), false, &[URLS[0], URLS[0]]),
                    START
                )
                .is_err()
        );
    }

    #[test]
    fn pilot_create_replay_uses_the_original_goal_after_edit_and_history_rotation() {
        let directory = Directory::new();
        let mut store = directory.open();
        let task = create(&mut store, false, &URLS[..1]);
        store
            .request(
                OWNER,
                Request::EditGoal {
                    id: task.id.clone(),
                    version: task.version,
                    goal: "Edited goal".into(),
                },
                START,
            )
            .unwrap();
        drop(store);

        let path = directory.0.join("tasks.json");
        let mut pilot: serde_json::Value =
            serde_json::from_slice(&fs::read(&path).unwrap()).unwrap();
        pilot.as_object_mut().unwrap().remove("requests");
        fs::write(path, serde_json::to_vec(&pilot).unwrap()).unwrap();

        let mut store = directory.open();
        for offset in 0..=RUN_HISTORY as u64 {
            let time = START + offset;
            let job = store.claim(time).unwrap().unwrap();
            store.finish(&job, evidence(1), time).unwrap();
            let completed = store.tasks(OWNER).remove(0);
            change(&mut store, &completed, Action::RunNow, time).unwrap();
            assert_eq!(
                change(&mut store, &completed, Action::RunNow, time).err(),
                Some(STALE)
            );
        }
        drop(store);

        let mut store = directory.open();
        let saved = store.tasks(OWNER).remove(0);
        assert_ne!(saved.runs[0].id, task.runs[0].id);
        let replay = store
            .request(OWNER, creation(&task.id, false, &URLS[..1]), START + DAY)
            .unwrap()
            .remove(0);
        assert_eq!(replay.version, saved.version);
        assert_eq!(replay.goal, "Edited goal");
        assert!(
            serde_json::to_value(replay)
                .unwrap()
                .get("requests")
                .is_none()
        );
    }

    #[test]
    fn recovery_keeps_completed_steps_and_discards_stale_completions() {
        let directory = Directory::new();
        let mut original = directory.open();
        create(&mut original, false, &URLS);
        let first = original.claim(START).unwrap().unwrap();
        original.finish(&first, evidence(1), START + 1).unwrap();
        let interrupted = original.claim(START + 1).unwrap().unwrap();
        assert_eq!(interrupted.step, 1);
        assert!(Store::open(&directory.0).is_err());
        drop(original);
        // An interrupted write must leave the committed checkpoint readable.
        fs::write(directory.0.join("tasks.next"), b"unfinished write").unwrap();

        let mut restored = directory.open();
        let before = restored.tasks(OWNER).remove(0);
        assert!(!restored.active(&interrupted, START + 2));
        restored
            .finish(&interrupted, evidence(9), START + 2)
            .unwrap();
        assert_eq!(restored.tasks(OWNER)[0].version, before.version);
        assert!(restored.claim(START + 2).unwrap().is_none());
        let recovered = restored.claim(START + 1 + LEASE).unwrap().unwrap();
        assert_eq!(recovered.run, interrupted.run);
        assert_eq!(recovered.step, interrupted.step);
        assert_eq!(recovered.attempt, 2);
        restored
            .finish(&interrupted, evidence(9), START + 2 + LEASE)
            .unwrap();
        assert!(restored.active(&recovered, START + 2 + LEASE));
        restored
            .finish(&recovered, evidence(2), START + 2 + LEASE)
            .unwrap();
        let task = restored.tasks(OWNER).remove(0);
        assert_eq!(task.status, Status::Completed);
        assert_eq!(task.runs.len(), 1);
        assert_eq!(task.sources[0].digest, Some([1; 32]));
        assert_eq!(task.sources[1].digest, Some([2; 32]));
    }

    #[test]
    fn failed_finish_blocks_only_its_owner_until_a_scheduler_write_recovers_the_run() {
        let directory = Directory::new();
        let mut store = directory.open();
        let task = create(&mut store, false, &URLS);
        let other = store
            .request(
                OTHER,
                creation(&Uuid::new_v4().to_string(), false, &URLS[..1]),
                START,
            )
            .unwrap()
            .remove(0);
        let first = store.claim(START).unwrap().unwrap();
        store.finish(&first, evidence(1), START + 1).unwrap();
        let interrupted = store.claim(START + 1).unwrap().unwrap();

        let staging = directory.0.join("tasks.next");
        fs::create_dir(&staging).unwrap();
        assert_eq!(
            store.finish(&interrupted, evidence(2), START + 2),
            Err(STORAGE_ERROR)
        );
        let listed = store
            .request(OWNER, Request::List, START + 2)
            .unwrap()
            .remove(0);
        assert_eq!(listed.status, Status::Running);
        assert_eq!(listed.sources[0].digest, Some([1; 32]));
        assert!(listed.sources[1].digest.is_none());
        assert!(store.scheduler_storage_blocked(OWNER));
        assert!(!store.scheduler_storage_blocked(OTHER));

        fs::remove_dir(staging).unwrap();
        let other_job = store.claim(START + 3).unwrap().unwrap();
        assert_eq!(other_job.task, other.id);
        store.finish(&other_job, evidence(3), START + 4).unwrap();
        assert!(store.claim(START + LEASE).unwrap().is_none());
        assert!(store.scheduler_storage_blocked(OWNER));
        assert!(!store.scheduler_storage_blocked(OTHER));

        let recovered = store.claim(START + 1 + LEASE).unwrap().unwrap();
        assert_eq!(recovered.run, task.runs[0].id);
        assert_eq!((recovered.step, recovered.attempt), (1, 2));
        assert!(!store.scheduler_storage_blocked(OWNER));
        store
            .finish(&recovered, evidence(4), START + 2 + LEASE)
            .unwrap();
        drop(store);

        let saved = directory.open().tasks(OWNER).remove(0);
        assert_eq!(saved.runs.len(), 1);
        assert_eq!(saved.runs[0].id, task.runs[0].id);
        assert_eq!(saved.status, Status::Completed);
        assert_eq!(saved.sources[0].digest, Some([1; 32]));
        assert_eq!(saved.sources[1].digest, Some([4; 32]));
    }

    #[test]
    fn failed_claim_blocks_each_owner_whose_task_changed_in_the_batch() {
        let directory = Directory::new();
        let mut store = directory.open();
        let task = create(&mut store, false, &URLS);
        let other = store
            .request(
                OTHER,
                creation(&Uuid::new_v4().to_string(), false, &URLS),
                START + 1,
            )
            .unwrap()
            .remove(0);

        let staging = directory.0.join("tasks.next");
        fs::create_dir(&staging).unwrap();
        assert_eq!(store.claim(task.expires_at).err(), Some(STORAGE_ERROR));
        assert!(store.scheduler_storage_blocked(OWNER));
        assert!(store.scheduler_storage_blocked(OTHER));
        assert_eq!(store.tasks(OWNER)[0].status, Status::Queued);
        assert_eq!(store.tasks(OTHER)[0].runs[0].steps[0].attempts, 0);

        fs::remove_dir(staging).unwrap();
        let recovered = store.claim(task.expires_at).unwrap().unwrap();
        assert_eq!(recovered.run, other.runs[0].id);
        assert_eq!(recovered.attempt, 1);
        assert_eq!(store.tasks(OWNER)[0].status, Status::Expired);
        assert!(!store.scheduler_storage_blocked(OWNER));
        assert!(!store.scheduler_storage_blocked(OTHER));
    }

    #[test]
    fn cancelling_the_last_blocked_task_after_storage_recovers_clears_the_warning() {
        let directory = Directory::new();
        let mut store = directory.open();
        let task = create(&mut store, false, &URLS[..1]);
        let job = store.claim(START).unwrap().unwrap();

        let staging = directory.0.join("tasks.next");
        fs::create_dir(&staging).unwrap();
        assert_eq!(
            store.finish(&job, evidence(1), START + 1),
            Err(STORAGE_ERROR)
        );
        assert!(store.scheduler_storage_blocked(OWNER));
        assert_eq!(
            change(&mut store, &task, Action::Cancel, START + 2).err(),
            Some(STORAGE_ERROR)
        );
        assert!(store.scheduler_storage_blocked(OWNER));

        fs::remove_dir(staging).unwrap();
        let cancelled = change(&mut store, &task, Action::Cancel, START + 3)
            .unwrap()
            .remove(0);
        assert_eq!(cancelled.status, Status::Cancelled);
        assert_eq!(cancelled.runs[0].id, job.run);
        assert!(!store.scheduler_storage_blocked(OWNER));
        assert!(store.claim(START + LEASE).unwrap().is_none());
        assert!(!store.scheduler_storage_blocked(OWNER));
    }

    #[test]
    fn cancellation_preserves_warnings_for_other_affected_tasks() {
        let directory = Directory::new();
        let mut store = directory.open();
        let first = create(&mut store, false, &URLS[..1]);
        let second = create(&mut store, false, &URLS[..1]);
        let unaffected = create(&mut store, false, &URLS[..1]);
        let first_job = store.claim(START).unwrap().unwrap();
        let second_job = store.claim(START).unwrap().unwrap();

        let staging = directory.0.join("tasks.next");
        fs::create_dir(&staging).unwrap();
        for job in [&first_job, &second_job] {
            assert_eq!(
                store.finish(job, evidence(1), START + 1),
                Err(STORAGE_ERROR)
            );
        }
        fs::remove_dir(staging).unwrap();

        change(&mut store, &first, Action::Cancel, START + 2).unwrap();
        assert!(store.scheduler_storage_blocked(OWNER));
        let tasks = change(&mut store, &second, Action::Cancel, START + 2).unwrap();
        assert!(!store.scheduler_storage_blocked(OWNER));
        assert!(
            tasks
                .iter()
                .any(|task| task.id == unaffected.id && task.status == Status::Queued)
        );
    }

    #[test]
    fn list_reconciles_expired_work_only_after_saving_it() {
        let directory = Directory::new();
        let mut store = directory.open();
        let first = create(&mut store, false, &URLS[..1]);
        let second = store
            .request(
                OWNER,
                creation(&Uuid::new_v4().to_string(), false, &URLS[..1]),
                START + 1,
            )
            .unwrap()
            .remove(0);
        let expiry = first.expires_at;
        let first_job = store.claim(expiry - 2).unwrap().unwrap();
        let second_job = store.claim(expiry - 2).unwrap().unwrap();

        let staging = directory.0.join("tasks.next");
        fs::create_dir(&staging).unwrap();
        for job in [&first_job, &second_job] {
            assert_eq!(
                store.finish(job, evidence(1), expiry - 1),
                Err(STORAGE_ERROR)
            );
        }
        assert_eq!(
            store.request(OWNER, Request::List, expiry).err(),
            Some(STORAGE_ERROR)
        );
        assert!(store.scheduler_storage_blocked(OWNER));
        fs::remove_dir(staging).unwrap();

        let tasks = store.request(OWNER, Request::List, expiry).unwrap();
        assert_eq!(tasks[1].status, Status::Expired);
        assert_eq!(tasks[0].status, Status::Running);
        assert!(store.scheduler_storage_blocked(OWNER));

        let tasks = store
            .request(OWNER, Request::List, second.expires_at)
            .unwrap();
        assert!(tasks.iter().all(|task| task.status == Status::Expired));
        assert!(!store.scheduler_storage_blocked(OWNER));
        assert!(store.claim(second.expires_at).unwrap().is_none());
        drop(store);
        assert!(
            directory
                .open()
                .tasks(OWNER)
                .iter()
                .all(|task| task.status == Status::Expired)
        );
    }

    #[test]
    fn deleting_a_terminal_task_clears_its_warning_after_the_delete_is_saved() {
        let directory = Directory::new();
        let mut store = directory.open();
        create(&mut store, false, &URLS[..1]);
        let job = store.claim(START).unwrap().unwrap();

        let staging = directory.0.join("tasks.next");
        fs::create_dir(&staging).unwrap();
        assert_eq!(
            store.finish(&job, evidence(1), START + 1),
            Err(STORAGE_ERROR)
        );
        // Model a renamed terminal snapshot with an unconfirmed directory sync.
        store.current.tasks[0].finish(job.step, evidence(1), START + 1);
        let terminal = store.tasks(OWNER).remove(0);
        assert_eq!(terminal.status, Status::Completed);
        assert_eq!(
            change(&mut store, &terminal, Action::Delete, START + 2).err(),
            Some(STORAGE_ERROR)
        );
        assert!(store.scheduler_storage_blocked(OWNER));
        assert_eq!(store.tasks(OWNER).len(), 1);

        fs::remove_dir(staging).unwrap();
        assert!(
            change(&mut store, &terminal, Action::Delete, START + 3)
                .unwrap()
                .is_empty()
        );
        assert!(!store.scheduler_storage_blocked(OWNER));
        drop(store);
        assert!(directory.open().tasks(OWNER).is_empty());
    }

    #[test]
    fn successful_scheduler_writes_preserve_warnings_for_other_work_by_the_same_owner() {
        let directory = Directory::new();
        let mut store = directory.open();
        let first = create(&mut store, false, &URLS[..1]);
        let second = create(&mut store, false, &URLS[..1]);
        let first_job = store.claim(START).unwrap().unwrap();

        let staging = directory.0.join("tasks.next");
        fs::create_dir(&staging).unwrap();
        assert_eq!(
            store.finish(&first_job, evidence(1), START + 1),
            Err(STORAGE_ERROR)
        );
        fs::remove_dir(staging).unwrap();

        let second_job = store.claim(START + 2).unwrap().unwrap();
        assert_eq!(second_job.task, second.id);
        store.finish(&second_job, evidence(2), START + 3).unwrap();
        assert!(store.scheduler_storage_blocked(OWNER));

        let recovered = store.claim(START + LEASE).unwrap().unwrap();
        assert_eq!(recovered.run, first.runs[0].id);
        assert_eq!(recovered.attempt, 2);
        assert!(!store.scheduler_storage_blocked(OWNER));
    }

    #[test]
    fn interrupted_attempts_exhaust_the_budget_and_allow_the_next_source() {
        let directory = Directory::new();
        let mut time = START;
        let mut store = directory.open();
        let created = create(&mut store, false, &URLS);
        for attempt in 1..=MAX_ATTEMPTS {
            let job = store.claim(time).unwrap().unwrap();
            assert_eq!((job.step, job.attempt), (0, attempt));
            drop(store);
            store = directory.open();
            assert!(store.claim(time + LEASE - 1).unwrap().is_none());
            time += LEASE;
        }
        let second = store.claim(time).unwrap().unwrap();
        assert_eq!((second.step, second.attempt), (1, 1));
        assert_eq!(second.run, created.runs[0].id);
        store.finish(&second, evidence(2), time + 1).unwrap();
        let task = store.tasks(OWNER).remove(0);
        assert_eq!(task.status, Status::Failed);
        let first = &task.runs[0].steps[0];
        assert_eq!(first.attempts, MAX_ATTEMPTS);
        assert_eq!(
            first.outcome.as_ref().unwrap().status,
            OutcomeStatus::Failed
        );
        assert_eq!(task.sources[1].digest, Some([2; 32]));
        assert!(store.claim(time + DAY).unwrap().is_none());
    }

    #[test]
    fn pause_and_cancel_invalidate_inflight_work_without_resetting_checkpoint() {
        let directory = Directory::new();
        let mut store = directory.open();
        let created = create(&mut store, false, &URLS);
        let first = store.claim(START).unwrap().unwrap();
        store.finish(&first, evidence(1), START + 1).unwrap();
        let second = store.claim(START + 1).unwrap().unwrap();

        // Stop works even if the UI observed the previous version.
        let paused = change(&mut store, &created, Action::Pause, START + 2)
            .unwrap()
            .remove(0);
        assert!(!store.active(&second, START + 2));
        assert!(store.claim(START + 2).unwrap().is_none());
        assert!(change(&mut store, &created, Action::Resume, START + 3).is_err());
        change(&mut store, &paused, Action::Resume, START + 3).unwrap();
        let resumed = store.claim(START + 3).unwrap().unwrap();
        assert_eq!(resumed.run, second.run);
        assert_eq!(resumed.step, 1);
        assert_eq!(resumed.attempt, 2);

        change(&mut store, &paused, Action::Cancel, START + 4).unwrap();
        store.finish(&resumed, evidence(2), START + 4).unwrap();
        let task = store.tasks(OWNER).remove(0);
        assert_eq!(task.status, Status::Cancelled);
        assert_eq!(task.sources[0].digest, Some([1; 32]));
        assert!(task.sources[1].digest.is_none());
        assert!(
            change(&mut store, &task, Action::Delete, START + 4)
                .unwrap()
                .is_empty()
        );
        drop(store);
        assert!(directory.open().tasks(OWNER).is_empty());
    }

    #[test]
    fn repeat_stop_requests_do_not_undo_resume_or_append_activity() {
        let directory = Directory::new();
        let mut store = directory.open();
        let task = create(&mut store, false, &URLS);
        let paused = change(&mut store, &task, Action::Pause, START + 1)
            .unwrap()
            .remove(0);
        let replay = change(&mut store, &task, Action::Pause, START + 1)
            .unwrap()
            .remove(0);
        assert_eq!(replay.version, paused.version);
        change(&mut store, &paused, Action::Resume, START + 2).unwrap();
        drop(store);

        let mut store = directory.open();
        let job = store.claim(START + 2).unwrap().unwrap();
        let replay = change(&mut store, &task, Action::Pause, START + 3)
            .unwrap()
            .remove(0);
        assert_eq!(replay.status, Status::Running);
        assert!(store.active(&job, START + 3));
        let cancelled = change(&mut store, &replay, Action::Cancel, START + 3)
            .unwrap()
            .remove(0);
        let duplicate = change(&mut store, &replay, Action::Cancel, START + 4)
            .unwrap()
            .remove(0);
        assert_eq!(duplicate.version, cancelled.version);
        assert!(!store.active(&job, START + 4));
    }

    #[test]
    fn expiry_during_read_discards_results_and_is_visible_without_a_scheduler_tick() {
        let directory = Directory::new();
        let mut store = directory.open();
        let created = create(&mut store, false, &URLS);
        let expiry = created.expires_at;
        let first = store.claim(expiry - 2).unwrap().unwrap();
        store.finish(&first, evidence(1), expiry - 1).unwrap();
        let second = store.claim(expiry - 1).unwrap().unwrap();

        assert!(!store.active(&second, expiry));
        store.finish(&second, evidence(2), expiry).unwrap();
        let expired = store
            .request(OWNER, Request::List, expiry)
            .unwrap()
            .remove(0);
        assert_eq!(expired.status, Status::Expired);
        assert_eq!(expired.runs[0].status, Status::Expired);
        assert!(expired.runs[0].steps[1].lease_until.is_none());
        assert!(expired.runs[0].steps[1].outcome.is_none());
        assert_eq!(expired.sources[0].digest, Some([1; 32]));
        assert!(expired.sources[1].digest.is_none());
        drop(store);
        let mut store = directory.open();
        assert!(store.claim(expiry).unwrap().is_none());
        assert_eq!(store.tasks(OWNER)[0].version, expired.version);
    }

    #[test]
    fn repeats_compare_checkpoints_and_do_not_backfill_missed_runs() {
        let directory = Directory::new();
        let mut store = directory.open();
        create(&mut store, true, &URLS[..1]);
        for (time, digest, expected) in [
            (START, 1, OutcomeStatus::Baseline),
            (START + 3 * DAY, 2, OutcomeStatus::Changed),
            (START + 4 * DAY + 1, 2, OutcomeStatus::Unchanged),
        ] {
            let job = store.claim(time).unwrap().unwrap();
            store.finish(&job, evidence(digest), time + 1).unwrap();
            let task = store.tasks(OWNER).remove(0);
            assert_eq!(task.status, Status::Scheduled);
            assert_eq!(
                task.runs.last().unwrap().steps[0]
                    .outcome
                    .as_ref()
                    .unwrap()
                    .status,
                expected
            );
            assert!(store.claim(time + 1).unwrap().is_none());
        }
        let time = START + 7 * DAY;
        assert!(store.claim(time).unwrap().is_none());
        let task = store.tasks(OWNER).remove(0);
        assert_eq!(task.runs.len(), 3);
        assert_eq!(task.status, Status::Expired);
        assert!(change(&mut store, &task, Action::RunNow, time).is_err());
    }

    #[test]
    fn transient_errors_retry_with_a_limit_and_terminal_errors_stop_recurring_runs() {
        let directory = Directory::new();
        let mut store = directory.open();
        create(&mut store, true, &URLS[..1]);
        for (time, attempt) in [(START, 1), (START + 5, 2), (START + 15, 3)] {
            let job = store.claim(time).unwrap().unwrap();
            assert_eq!(job.attempt, attempt);
            store.finish(&job, Err(ReadError::Temporary), time).unwrap();
            assert!(store.claim(time).unwrap().is_none());
        }
        let task = store.tasks(OWNER).remove(0);
        assert_eq!(task.status, Status::Failed);
        assert!(store.claim(START + DAY).unwrap().is_none());
        change(&mut store, &task, Action::RunNow, START + DAY).unwrap();
        let job = store.claim(START + DAY).unwrap().unwrap();
        store
            .finish(&job, Err(ReadError::RateLimited), START + DAY)
            .unwrap();
        assert!(store.claim(START + DAY + 5).unwrap().is_none());
        assert_eq!(store.tasks(OWNER)[0].status, Status::Failed);
    }
}
