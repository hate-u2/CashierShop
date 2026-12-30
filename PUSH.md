# Push CashierShop to GitHub

Repo: https://github.com/hate-u2/CashierShop


Open one folder at a time in VS Code and use its terminal.

## Push

```bash
git branch --show-current   # must say: main
```

```bash
git pull
git add .
git status
git commit -m "Updates to CashierShop vx.x.x"
git push
```

## First-time setup (only once)

Don't have the project yet:

```bash
git remote add origin https://github.com/hate-u2/CashierShop.git
git branch -M main
git push -u origin main
```
