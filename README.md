# bunny log 🐇📜

## what is it
bunny log is a single-user, microblogging site that uses atproto
to store posts as "entries" inside of a "log". if you are feeling
fancy you can call it a _blog ✨_ (obviously blog stands for "bunny log",
_duh_)

the idea is that you log things into your account and everyone
(yes everyone) can read it, but not directly interact with it

well they can interact with it if you crosspost to bluesky but
this is always opt-in via a toggle when writting an entry

## why

because i was bored and got sick of bluesky at one point

this may sound like a very stupid idea but like hear me out

it works

and it works damn well

only downside is that everything is done client side, which i will later
fix by writing an appview, but that will come once the time is right

## well how does it look like

it looks like [this](https://log.bunniesin.space), but you can theme it
to look however you want it to look.

## lexicons

lexicons are available on the `lexicons/` directory and are published under
my account, `bunniesin.space`

you can read the schema more comfortably (and point agents at it) in
[lexicon.garden](https://lexicon.garden/lexicon/did:plc:gijpvbkdbr56kazbdjhfvb3d/space.bunniesin.log.entry)


## developing

install the dependencies:
```bash
pnpm install
```

run the development server:
```bash
pnpm dev
```

this bundles the atproto dependencies, compiles the ClojureScript sources with
shadow-cljs, and serves the app on <http://127.0.0.1:8000> with hot reload.

> use `127.0.0.1`, not `localhost`: the atproto OAuth client refuses to start
> from a non-loopback hostname and will redirect you there anyway.

the app lives in `src/bunnylog/`, and `src/bunnylog/config.cljs` is where the
operator account, contacts, and allowed DIDs are configured.

this could probably be moved into a build-time step while reading a config file but
w/e we ball.

you can build the production site into `dist` with:
```bash
pnpm build
```

or, with [nix](https://nixos.org), build it into `result/` with:
```bash
nix build
```

and that's about it

## license

the entire project is licensed under MIT, please read
[LICENSE.md](./LICENSE.md) for details.

## ai disclosure

this was ported from js to clojurescript because i felt like it

the original bunny log is still available (last commit was b6486c8776a3566da1eff80da18002bf5e0acf6d),
but the code is _really_ messy; you can tell i wrote the code myself by how messy it is

i do believe that humans (and bunnies) must still read & write code, and that these
machines will not replace us, but sometimes you feel bored and need something to change to get
motivated again

that is to say, the port was done in a single prompt using llms

**but** i do understand the code **and** i'll still write the code myself whenever i feel like
pointing a machine at it is a waste of time

these things take time and motivation, and none of these things are free in life. and sometimes
we need to take shortcuts to make the most of it