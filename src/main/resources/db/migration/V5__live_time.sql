-- How long Ableton Live was in front and in use, per day and set. Which track a set belongs to is worked out when it is read.
CREATE TABLE live_time (
    day      TEXT NOT NULL,
    set_name TEXT NOT NULL,
    seconds  INTEGER NOT NULL,
    PRIMARY KEY (day, set_name)
);
